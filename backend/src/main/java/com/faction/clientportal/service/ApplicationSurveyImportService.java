package com.faction.clientportal.service;

import com.faction.clientportal.dto.SurveyImportRequest;
import com.faction.clientportal.dto.SurveyImportResultDto;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.SurveyTemplateQuestion;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Imports one application's answers from an old questionnaire export into its survey for a
 * template. Re-runnable: the same request twice gives the same result. See the "Importing existing
 * questionnaires" section of the application surveys design.
 *
 * <ul>
 *   <li>The template is found by name (case-insensitive) or created; question texts it lacks are
 *       appended as free text. Existing questions are never changed.</li>
 *   <li>Answers match questions by text, case-insensitive and trimmed. DROPDOWN and YES_NO answers
 *       are stored as the option's own spelling, or blank with a warning when nothing matches.</li>
 *   <li>A new survey is COMPLETE ("Imported", the given date or none). An existing one keeps its
 *       status and, unless a date is given, its completion stamp.</li>
 *   <li>Every imported answer is also its own baseline, so nothing shows as Changed. No chat
 *       messages are posted and no assessment requests are touched.</li>
 *   <li>A dry run computes all of this on copies and saves nothing.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ApplicationSurveyImportService {

    static final String DEFAULT_COMPLETED_BY = "Imported";
    private static final String NOT_SET = "-not set-";
    private static final List<String> YES_NO_OPTIONS = List.of("Yes", "No");

    private final ApplicationRepository applicationRepository;
    private final ApplicationSurveyRepository surveyRepository;
    private final SurveyTemplateRepository templateRepository;

    @Transactional
    public SurveyImportResultDto importAnswers(SurveyImportRequest req, boolean dryRun, String username,
                                               Authentication auth) {
        String templateName = req == null ? null : trimToNull(req.getTemplateName());
        String appId = req == null ? null : trimToNull(req.getAppId());
        if (templateName == null) throw new IllegalArgumentException("templateName is required");
        if (appId == null) throw new IllegalArgumentException("appId is required");

        Application application = findApplication(appId);
        List<String> warnings = new ArrayList<>();
        Map<String, Incoming> answers = collectAnswers(req.getAnswers(), warnings);

        // ---- template: found or created, missing questions appended (on a copy) ----
        Optional<SurveyTemplate> found = templateRepository.findByNameIgnoreCaseOrderByCreatedAtAsc(templateName)
                .stream().findFirst();
        if (found.isEmpty() && !holds(auth, Permission.SURVEY_TEMPLATES_CREATE)) {
            throw new AccessDeniedException("Creating survey template \"" + templateName + "\" needs "
                    + Permission.SURVEY_TEMPLATES_CREATE.getPermission());
        }
        if (found.isPresent() && !found.get().isActive()) {
            warnings.add("Template \"" + found.get().getName() + "\" is inactive; the survey was still imported");
        }
        List<SurveyTemplateQuestion> questions = found.map(t -> copyQuestions(t.getQuestions()))
                .orElseGet(ArrayList::new);
        Map<String, SurveyTemplateQuestion> questionsByText = new LinkedHashMap<>();
        for (SurveyTemplateQuestion q : questions) questionsByText.putIfAbsent(key(q.getText()), q);
        int nextOrder = questions.stream().mapToInt(SurveyTemplateQuestion::getOrder).max().orElse(-1) + 1;
        boolean appended = false;
        for (Incoming in : answers.values()) {
            if (questionsByText.containsKey(in.key)) continue;
            SurveyTemplateQuestion q = SurveyTemplateQuestion.builder()
                    .id(UUID.randomUUID().toString())
                    .text(in.questionText)
                    .fieldType(SurveyFieldType.TEXTAREA)
                    .order(nextOrder++)
                    .build();
            questions.add(q);
            questionsByText.put(in.key, q);
            appended = true;
        }
        String templateAction = found.isEmpty() ? "CREATED" : appended ? "UPDATED" : "UNCHANGED";

        // ---- survey: existing or new, responses on a copy ----
        Optional<ApplicationSurvey> existing = found.flatMap(t ->
                surveyRepository.findByApplicationIdAndTemplateId(application.getId(), t.getId()));
        List<SurveyResponse> responses = existing.map(s -> copyResponses(s.getResponses())).orElseGet(ArrayList::new);
        boolean hadBaseline = existing.map(ApplicationSurvey::isBaselineSet).orElse(false);
        Set<String> present = responses.stream().map(SurveyResponse::getQuestionId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        for (SurveyTemplateQuestion q : questions) {
            if (present.contains(q.getId())) continue;
            responses.add(SurveyResponse.builder()
                    .questionId(q.getId())
                    .questionText(q.getText())
                    .fieldType(q.getFieldType())
                    .dropdownOptions(q.getDropdownOptions() == null ? null : new ArrayList<>(q.getDropdownOptions()))
                    .order(q.getOrder())
                    .build());
        }
        responses.sort(Comparator.comparingInt(SurveyResponse::getOrder));
        if (!hadBaseline) {
            // First baseline: everything as it stands is "unchanged", so no Changed markers appear.
            responses.forEach(r -> r.setPreviousAnswer(r.getAnswer()));
        }

        Map<String, SurveyResponse> responsesById = new LinkedHashMap<>();
        for (SurveyResponse r : responses) {
            if (r.getQuestionId() != null) responsesById.putIfAbsent(r.getQuestionId(), r);
        }
        for (Incoming in : answers.values()) {
            SurveyResponse response = responsesById.get(questionsByText.get(in.key).getId());
            String value = resolveAnswer(response, in, warnings);
            response.setAnswer(value);
            response.setPreviousAnswer(value);
        }

        SurveyImportResultDto.SurveyImportResultDtoBuilder result = SurveyImportResultDto.builder()
                .applicationId(application.getId())
                .applicationName(application.getName())
                .action(existing.isPresent() ? "UPDATED" : "CREATED")
                .templateAction(templateAction)
                .warnings(warnings)
                .dryRun(dryRun);
        if (dryRun) {
            return result.surveyId(existing.map(ApplicationSurvey::getId).orElse(null)).build();
        }

        // ---- write ----
        Instant now = Instant.now();
        SurveyTemplate template;
        if (found.isPresent()) {
            template = found.get();
            if (appended) {
                template.setQuestions(questions);
                template.setLastUpdatedBy(username);
                template.setUpdatedAt(now);
                template = templateRepository.save(template);
            }
        } else {
            template = templateRepository.save(SurveyTemplate.builder()
                    .name(templateName)
                    .questions(questions)
                    .active(true)
                    .createdBy(username)
                    .lastUpdatedBy(username)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
        }

        String completedBy = Optional.ofNullable(trimToNull(req.getCompletedBy())).orElse(DEFAULT_COMPLETED_BY);
        ApplicationSurvey survey;
        if (existing.isPresent()) {
            survey = existing.get();
            if (survey.getStatus() == SurveyStatus.COMPLETE && req.getCompletedAt() != null) {
                survey.setCompletedAt(req.getCompletedAt());
                survey.setCompletedBy(completedBy);
            }
        } else {
            survey = ApplicationSurvey.builder()
                    .applicationId(application.getId())
                    .templateId(template.getId())
                    .templateName(template.getName())
                    .status(SurveyStatus.COMPLETE)
                    .completedBy(completedBy)
                    .completedAt(req.getCompletedAt())
                    .createdBy(username)
                    .createdAt(now)
                    .build();
        }
        survey.setResponses(responses);
        survey.setBaselineSet(true);
        survey.setLastUpdatedBy(username);
        survey.setUpdatedAt(now);
        survey = surveyRepository.save(survey);
        return result.surveyId(survey.getId()).build();
    }

    /** One incoming answer: the question as sent (trimmed), its match key, and the cleaned value. */
    private record Incoming(String questionText, String key, String value) {}

    /** Answers keyed by question; a question repeated in the request keeps its last answer. */
    private static Map<String, Incoming> collectAnswers(List<SurveyImportRequest.Answer> answers, List<String> warnings) {
        Map<String, Incoming> byKey = new LinkedHashMap<>();
        if (answers == null) return byKey;
        for (SurveyImportRequest.Answer a : answers) {
            if (a == null) continue;
            String question = trimToNull(a.getQuestion());
            if (question == null) {
                if (trimToNull(a.getAnswer()) != null) warnings.add("Skipped an answer with no question text");
                continue;
            }
            String key = key(question);
            Incoming previous = byKey.remove(key); // re-insert so the order is that of the last occurrence
            byKey.put(key, new Incoming(previous != null ? previous.questionText : question, key, clean(a.getAnswer())));
        }
        return byKey;
    }

    /**
     * The value to store for a question: free text as given; DROPDOWN and YES_NO matched
     * case-insensitively to an option and stored in that option's spelling, or null plus a warning.
     */
    private static String resolveAnswer(SurveyResponse response, Incoming in, List<String> warnings) {
        if (in.value == null) return null;
        SurveyFieldType type = response.getFieldType() == null ? SurveyFieldType.TEXTAREA : response.getFieldType();
        List<String> options = switch (type) {
            case YES_NO -> YES_NO_OPTIONS;
            case DROPDOWN -> response.getDropdownOptions() == null ? List.of() : response.getDropdownOptions();
            case TEXTAREA -> null;
        };
        if (options == null) return in.value;
        for (String option : options) {
            if (option != null && option.trim().equalsIgnoreCase(in.value)) return option;
        }
        warnings.add("\"" + response.getQuestionText() + "\": \"" + in.value + "\" is not one of the options ("
                + String.join(", ", options) + "); left blank");
        return null;
    }

    private Application findApplication(String appId) {
        List<Application> live = applicationRepository.findAllByAppIdIgnoreCase(appId).stream()
                .filter(a -> a.getDeletedAt() == null)
                .toList();
        Optional<Application> exact = live.stream().filter(a -> appId.equals(a.getAppId())).findFirst();
        if (exact.isPresent()) return exact.get();
        if (live.size() == 1) return live.get(0);
        if (live.isEmpty()) throw new ResourceNotFoundException("No application with App ID \"" + appId + "\"");
        throw new IllegalArgumentException("App ID \"" + appId + "\" matches more than one application");
    }

    private static boolean holds(Authentication auth, Permission permission) {
        if (auth == null) return true;
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(a -> "super_admin".equals(a) || permission.getPermission().equals(a));
    }

    /** Trimmed text; blank and "-Not Set-" (any case) mean no answer. */
    static String clean(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null || trimmed.toLowerCase(Locale.ROOT).equals(NOT_SET)) return null;
        return trimmed;
    }

    private static String key(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static List<SurveyTemplateQuestion> copyQuestions(List<SurveyTemplateQuestion> questions) {
        List<SurveyTemplateQuestion> copy = new ArrayList<>();
        if (questions == null) return copy;
        for (SurveyTemplateQuestion q : questions) {
            copy.add(SurveyTemplateQuestion.builder().id(q.getId()).text(q.getText()).fieldType(q.getFieldType())
                    .dropdownOptions(q.getDropdownOptions() == null ? null : new ArrayList<>(q.getDropdownOptions()))
                    .order(q.getOrder()).build());
        }
        return copy;
    }

    private static List<SurveyResponse> copyResponses(List<SurveyResponse> responses) {
        List<SurveyResponse> copy = new ArrayList<>();
        if (responses == null) return copy;
        for (SurveyResponse r : responses) {
            copy.add(SurveyResponse.builder().questionId(r.getQuestionId()).questionText(r.getQuestionText())
                    .fieldType(r.getFieldType())
                    .dropdownOptions(r.getDropdownOptions() == null ? null : new ArrayList<>(r.getDropdownOptions()))
                    .answer(r.getAnswer()).previousAnswer(r.getPreviousAnswer()).order(r.getOrder()).build());
        }
        return copy;
    }
}
