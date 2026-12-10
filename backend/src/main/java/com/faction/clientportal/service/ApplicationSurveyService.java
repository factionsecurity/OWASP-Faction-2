package com.faction.clientportal.service;

import com.faction.clientportal.dto.ApplicationDto;
import com.faction.clientportal.dto.ApplicationSurveyDto;
import com.faction.clientportal.dto.AssessmentSurveyRequestDto;
import com.faction.clientportal.dto.GlobalSearchResultDto;
import com.faction.clientportal.dto.SurveyResponseDto;
import com.faction.clientportal.dto.UpdateApplicationSurveyRequest;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * One living survey per application and template. Assessments link to it through
 * {@link AssessmentSurveyRequest} rows: assigning reopens a completed survey, one completion
 * confirms every open request, and removing the last open request of an unchanged survey restores
 * its previous completion. Every {@link Authentication} parameter may be null, meaning an internal
 * caller that is not access-checked.
 */
@Service
@RequiredArgsConstructor
public class ApplicationSurveyService {

    private final ApplicationSurveyRepository surveyRepository;
    private final AssessmentSurveyRequestRepository requestRepository;
    private final AssessmentRepository assessmentRepository;
    private final ApplicationRepository applicationRepository;
    private final SurveyTemplateRepository templateRepository;
    private final ApplicationService applicationService;
    private final AccessScopeService accessScopeService;

    // ---------- assessment side ----------

    @Transactional
    public AssessmentSurveyRequestDto assign(String assessmentId, String templateId, String username,
                                             Authentication auth) {
        Assessment assessment = findAssessment(assessmentId);
        if (auth != null) accessScopeService.checkAssessmentEditAccess(auth, assessment);
        String applicationId = assessment.getApplicationId();

        Optional<ApplicationSurvey> existing = surveyRepository.findByApplicationIdAndTemplateId(applicationId, templateId);
        if (existing.isPresent()) {
            // Re-assigning a survey this assessment already requested is a full no-op.
            Optional<AssessmentSurveyRequest> current = requestRepository
                    .findByAssessmentIdAndApplicationSurveyId(assessmentId, existing.get().getId());
            if (current.isPresent()) {
                return toRequestDto(current.get(), existing.get(), assessment);
            }
        }

        ApplicationSurvey survey;
        String message;
        if (existing.isEmpty()) {
            survey = surveyRepository.save(newSurvey(applicationId, templateId, username));
            message = "**Survey assigned**: \"" + survey.getTemplateName() + "\" was added to assessment \""
                    + assessment.getName() + "\" by {actor}. [Complete the survey](" + link(survey) + ")";
        } else {
            survey = existing.get();
            if (survey.getStatus() == SurveyStatus.COMPLETE) {
                // Reopen against a fresh baseline; an already-open survey keeps the one it has.
                reopen(survey, username);
                survey = surveyRepository.save(survey);
            }
            message = reviewRequestedMessage(survey, assessment);
        }

        AssessmentSurveyRequest request = requestRepository.save(AssessmentSurveyRequest.builder()
                .assessmentId(assessmentId)
                .applicationSurveyId(survey.getId())
                .requestedBy(username)
                .requestedAt(Instant.now())
                .build());
        applicationService.addSystemComment(applicationId, message, username);
        return toRequestDto(request, survey, assessment);
    }

    public List<AssessmentSurveyRequestDto> getForAssessment(String assessmentId, Authentication auth) {
        Assessment assessment = findAssessment(assessmentId);
        if (auth != null) accessScopeService.checkAssessmentAccess(auth, assessment);
        List<AssessmentSurveyRequestDto> result = new ArrayList<>();
        for (AssessmentSurveyRequest request : requestRepository.findByAssessmentId(assessmentId)) {
            surveyRepository.findById(request.getApplicationSurveyId())
                    .ifPresent(survey -> result.add(toRequestDto(request, survey, assessment)));
        }
        return result;
    }

    @Transactional
    public void removeFromAssessment(String assessmentId, String requestId, Authentication auth) {
        Assessment assessment = findAssessment(assessmentId);
        if (auth != null) accessScopeService.checkAssessmentEditAccess(auth, assessment);
        AssessmentSurveyRequest request = requestRepository.findById(requestId)
                .filter(r -> r.getAssessmentId().equals(assessmentId))
                .orElseThrow(() -> new ResourceNotFoundException("Survey request not found: " + requestId));
        requestRepository.delete(request);
        surveyRepository.findById(request.getApplicationSurveyId()).ifPresent(this::restoreIfIdle);
    }

    /** Called after an assessment is soft-deleted: its requests are kept but no longer count. */
    @Transactional
    public void onAssessmentDeleted(String assessmentId) {
        for (AssessmentSurveyRequest request : requestRepository.findByAssessmentId(assessmentId)) {
            if (request.getConfirmedAt() == null) {
                surveyRepository.findById(request.getApplicationSurveyId()).ifPresent(this::restoreIfIdle);
            }
        }
    }

    /**
     * Called after an assessment's applicationId changed: its requests leave the old application's
     * surveys (by the remove rule) and are re-assigned for the same templates on the new one.
     */
    @Transactional
    public void onAssessmentApplicationChanged(String assessmentId, String oldApplicationId, String username) {
        Set<String> templateIds = new LinkedHashSet<>();
        for (AssessmentSurveyRequest request : requestRepository.findByAssessmentId(assessmentId)) {
            Optional<ApplicationSurvey> survey = surveyRepository.findById(request.getApplicationSurveyId());
            survey.ifPresent(s -> templateIds.add(s.getTemplateId()));
            requestRepository.delete(request);
            survey.ifPresent(this::restoreIfIdle);
        }
        for (String templateId : templateIds) {
            assign(assessmentId, templateId, username, null);
        }
    }

    // ---------- application side ----------

    public List<ApplicationSurveyDto> getForApplication(String applicationId, Authentication auth) {
        findApplication(applicationId, auth);
        return surveyRepository.findByApplicationIdOrderByCreatedAtAsc(applicationId).stream()
                .map(s -> toDto(s, auth, false))
                .collect(Collectors.toList());
    }

    public ApplicationSurveyDto get(String applicationId, String surveyId, Authentication auth) {
        findApplication(applicationId, auth);
        return toDto(findSurvey(applicationId, surveyId), auth, true);
    }

    @Transactional
    public ApplicationSurveyDto update(String applicationId, String surveyId, UpdateApplicationSurveyRequest req,
                                       String username, Authentication auth) {
        findApplication(applicationId, auth);
        ApplicationSurvey survey = findSurvey(applicationId, surveyId);
        if (!canEdit(survey, auth)) {
            throw new AccessDeniedException("Access denied");
        }

        if (req.getResponses() != null) {
            survey.setResponses(mergeResponses(survey.getResponses(), req.getResponses()));
        }

        List<Assessment> confirmed = null;
        if (Boolean.TRUE.equals(req.getComplete()) && survey.getStatus() != SurveyStatus.COMPLETE) {
            Instant now = Instant.now();
            survey.setStatus(SurveyStatus.COMPLETE);
            survey.setCompletedBy(username);
            survey.setCompletedAt(now);
            // The review cycle is over: restoreIfIdle must not bring back the pre-reopen completion later.
            survey.setReopenedAt(null);
            confirmed = new ArrayList<>();
            for (AssessmentSurveyRequest request : openRequests(survey)) {
                Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(request.getAssessmentId())
                        .orElse(null);
                if (assessment == null) continue;
                request.setConfirmedBy(username);
                request.setConfirmedAt(now);
                requestRepository.save(request);
                confirmed.add(assessment);
            }
        } else if (Boolean.FALSE.equals(req.getComplete())) {
            survey.setStatus(SurveyStatus.INCOMPLETE);
            survey.setCompletedBy(null);
            survey.setCompletedAt(null);
        }

        survey.setLastUpdatedBy(username);
        survey.setUpdatedAt(Instant.now());
        ApplicationSurvey saved = surveyRepository.save(survey);

        if (confirmed != null) {
            String text = "**Survey completed**: \"" + saved.getTemplateName() + "\" was confirmed by {actor}";
            if (!confirmed.isEmpty()) {
                text += " for " + confirmed.stream().map(a -> "\"" + a.getName() + "\"")
                        .collect(Collectors.joining(", "));
            }
            applicationService.addSystemComment(applicationId, text + ".", username);
        }
        return toDto(saved, auth, true);
    }

    @Transactional
    public void delete(String applicationId, String surveyId, Authentication auth) {
        // Deleting a survey is staff-only: application owners may answer surveys, never remove them.
        if (auth != null && auth.getAuthorities().stream().noneMatch(a -> "super_admin".equals(a.getAuthority()))
                && accessScopeService.currentUser(auth).map(u -> Boolean.FALSE.equals(u.getIsInternal())).orElse(false)) {
            throw new AccessDeniedException("Access denied");
        }
        findApplication(applicationId, auth);
        ApplicationSurvey survey = findSurvey(applicationId, surveyId);
        requestRepository.deleteByApplicationSurveyId(survey.getId());
        surveyRepository.delete(survey);
    }

    // ---------- search ----------

    /** How much answer text a global search item shows around the match. */
    static final int SNIPPET_LENGTH = 80;

    /**
     * Global search's surveys group: applications with a survey answer containing {@code query},
     * scoped exactly like the Applications list (it is that list's {@code surveyText} filter), one
     * item per application. The item shows the first matching answer, taken from the
     * most recently updated matching survey, and is badged "Retired" when that survey's template
     * has been deactivated or deleted.
     */
    public Page<GlobalSearchResultDto.Item> searchByAnswer(String query, int size, Authentication auth) {
        Page<ApplicationDto> applications = applicationService.searchApplications(
                null, null, null, null, query, PageRequest.of(0, size, Sort.by("name")), auth);
        if (applications.getContent().isEmpty()) {
            return new PageImpl<>(List.of(), applications.getPageable(), applications.getTotalElements());
        }
        List<String> pageIds = applications.getContent().stream().map(ApplicationDto::getId).toList();
        Map<String, List<ApplicationSurvey>> byApplication = surveyRepository.findByApplicationIdIn(pageIds).stream()
                .sorted(Comparator.comparing(ApplicationSurvey::getUpdatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .collect(Collectors.groupingBy(ApplicationSurvey::getApplicationId));
        Set<String> templateIds = byApplication.values().stream().flatMap(List::stream)
                .map(ApplicationSurvey::getTemplateId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, SurveyTemplate> templates = templateRepository.findAllById(templateIds).stream()
                .collect(Collectors.toMap(SurveyTemplate::getId, Function.identity()));

        String lower = query == null ? "" : query.trim().toLowerCase();
        List<GlobalSearchResultDto.Item> items = new ArrayList<>();
        for (ApplicationDto app : applications.getContent()) {
            GlobalSearchResultDto.Item.ItemBuilder item = GlobalSearchResultDto.Item.builder()
                    .id(app.getId()).title(app.getName());
            firstMatch(byApplication.getOrDefault(app.getId(), List.of()), lower).ifPresent(match -> {
                SurveyTemplate template = templates.get(match.survey().getTemplateId());
                item.subtitle(match.survey().getTemplateName() + " · " + match.response().getQuestionText()
                        + ": " + snippet(match.response().getAnswer(), lower));
                item.badge(template == null || !template.isActive() ? "Retired" : null);
            });
            items.add(item.build());
        }
        return new PageImpl<>(items, applications.getPageable(), applications.getTotalElements());
    }

    private record AnswerMatch(ApplicationSurvey survey, SurveyResponse response) {}

    /** The first answer containing {@code lower}, surveys in the order given, questions in survey order. */
    private static Optional<AnswerMatch> firstMatch(List<ApplicationSurvey> surveys, String lower) {
        for (ApplicationSurvey survey : surveys) {
            if (survey.getResponses() == null) continue;
            Optional<SurveyResponse> response = survey.getResponses().stream()
                    .sorted(Comparator.comparingInt(SurveyResponse::getOrder))
                    .filter(r -> r.getAnswer() != null && r.getAnswer().toLowerCase().contains(lower))
                    .findFirst();
            if (response.isPresent()) return Optional.of(new AnswerMatch(survey, response.get()));
        }
        return Optional.empty();
    }

    /**
     * About {@value #SNIPPET_LENGTH} characters of an answer centred on the first case-insensitive
     * match of {@code query}, HTML tags stripped and whitespace collapsed, with "…" at a cut end.
     * When the match is not in the plain text (it was inside markup) the snippet starts at the top.
     */
    static String snippet(String answer, String query) {
        if (answer == null) return "";
        String text = answer.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        if (text.length() <= SNIPPET_LENGTH) return text;
        String q = query == null ? "" : query.trim().toLowerCase();
        int at = q.isEmpty() ? -1 : text.toLowerCase().indexOf(q);
        int start = at < 0 ? 0 : at + q.length() / 2 - SNIPPET_LENGTH / 2;
        start = Math.max(0, Math.min(start, text.length() - SNIPPET_LENGTH));
        int end = start + SNIPPET_LENGTH;
        return (start > 0 ? "…" : "") + text.substring(start, end).trim() + (end < text.length() ? "…" : "");
    }

    // ---------- rules ----------

    /**
     * Who may edit answers or toggle completion: internal callers and super admins always; external
     * users holding {@code survey:complete} plus an :owned/:org scope that reaches the application; staff only while an
     * open request from a non-deleted assessment they can edit exists.
     */
    public boolean canEdit(ApplicationSurvey s, Authentication auth) {
        if (auth == null) return true;
        Set<String> authorities = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        if (authorities.contains("super_admin")) return true;

        boolean external = accessScopeService.currentUser(auth)
                .map(u -> Boolean.FALSE.equals(u.getIsInternal()))
                .orElse(false);
        // checkApplicationAccess waves through callers holding no :owned/:org authority (it treats
        // them as internal), so an external caller must hold one of those scopes explicitly.
        boolean scoped = authorities.stream().anyMatch(a -> a.endsWith(":owned") || a.endsWith(":org"));
        if (external && scoped && authorities.contains(Permission.SURVEYS_COMPLETE.getPermission())) {
            Application application = applicationRepository.findById(s.getApplicationId()).orElse(null);
            if (application != null) {
                try {
                    accessScopeService.checkApplicationAccess(auth, application);
                    return true;
                } catch (AccessDeniedException ignored) {
                    // fall through to the request-based rule
                }
            }
        }

        for (AssessmentSurveyRequest request : openRequests(s)) {
            Optional<Assessment> assessment = assessmentRepository.findByIdAndDeletedAtIsNull(request.getAssessmentId());
            if (assessment.isEmpty()) continue;
            try {
                accessScopeService.checkAssessmentEditAccess(auth, assessment.get());
                return true;
            } catch (AccessDeniedException ignored) {
                // try the next request
            }
        }
        return false;
    }

    /** Answers changed since the last reopen; 0 until a survey has been reopened once. */
    public static int changedCount(ApplicationSurvey s) {
        if (!s.isBaselineSet() || s.getResponses() == null) return 0;
        return (int) s.getResponses().stream().filter(SurveyResponse::answerChanged).count();
    }

    /**
     * Puts a reopened survey back to its previous completion when nothing asks for it any more and
     * nothing has changed, so removing or deleting an assessment doesn't leave it stuck open.
     */
    private void restoreIfIdle(ApplicationSurvey survey) {
        if (survey.getStatus() != SurveyStatus.INCOMPLETE || survey.getReopenedAt() == null) return;
        if (!liveOpenRequests(survey).isEmpty() || changedCount(survey) != 0) return;
        survey.setStatus(SurveyStatus.COMPLETE);
        survey.setCompletedBy(survey.getPreviousCompletedBy());
        survey.setCompletedAt(survey.getPreviousCompletedAt());
        surveyRepository.save(survey);
    }

    private void reopen(ApplicationSurvey survey, String username) {
        survey.setStatus(SurveyStatus.INCOMPLETE);
        survey.setPreviousCompletedBy(survey.getCompletedBy());
        survey.setPreviousCompletedAt(survey.getCompletedAt());
        survey.setCompletedBy(null);
        survey.setCompletedAt(null);
        if (survey.getResponses() != null) {
            survey.getResponses().forEach(r -> r.setPreviousAnswer(r.getAnswer()));
        }
        survey.setBaselineSet(true);
        survey.setReopenedAt(Instant.now());
        survey.setLastUpdatedBy(username);
        survey.setUpdatedAt(Instant.now());
    }

    private ApplicationSurvey newSurvey(String applicationId, String templateId, String username) {
        SurveyTemplate template = templateRepository.findById(templateId)
                .orElseThrow(() -> new ResourceNotFoundException("Survey template not found: " + templateId));
        List<SurveyResponse> responses = template.getQuestions() == null ? new ArrayList<>() :
                template.getQuestions().stream()
                        .map(q -> SurveyResponse.builder()
                                .questionId(q.getId())
                                .questionText(q.getText())
                                .fieldType(q.getFieldType())
                                .dropdownOptions(q.getDropdownOptions())
                                .order(q.getOrder())
                                .build())
                        .collect(Collectors.toCollection(ArrayList::new));
        Instant now = Instant.now();
        return ApplicationSurvey.builder()
                .applicationId(applicationId)
                .templateId(template.getId())
                .templateName(template.getName())
                .status(SurveyStatus.INCOMPLETE)
                .responses(responses)
                .createdBy(username)
                .lastUpdatedBy(username)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    /**
     * Applies incoming answers to the stored responses by questionId. Only {@code answer} is taken
     * from the client; question text, field type, options, order and the reopen baseline stay as
     * stored. Stored questions missing from the payload are kept unchanged and unknown questionIds
     * are ignored.
     */
    private static List<SurveyResponse> mergeResponses(List<SurveyResponse> current, List<SurveyResponseDto> incoming) {
        List<SurveyResponse> merged = current == null ? new ArrayList<>() : new ArrayList<>(current);
        Map<String, SurveyResponse> byQuestion = merged.stream()
                .filter(r -> r.getQuestionId() != null)
                .collect(Collectors.toMap(SurveyResponse::getQuestionId, Function.identity(), (a, b) -> a));
        for (SurveyResponseDto dto : incoming) {
            if (dto == null || dto.getQuestionId() == null) continue;
            SurveyResponse existing = byQuestion.get(dto.getQuestionId());
            if (existing != null) existing.setAnswer(dto.getAnswer());
        }
        return merged;
    }

    private String reviewRequestedMessage(ApplicationSurvey survey, Assessment assessment) {
        return "**Survey review requested**: \"" + survey.getTemplateName() + "\" needs review for assessment \""
                + assessment.getName() + "\". Please confirm the answers are still accurate. [Review the survey]("
                + link(survey) + ")";
    }

    private static String link(ApplicationSurvey survey) {
        return "/applications/" + survey.getApplicationId() + "/edit?tab=surveys&survey=" + survey.getId();
    }

    private List<AssessmentSurveyRequest> openRequests(ApplicationSurvey survey) {
        return requestRepository.findByApplicationSurveyIdAndConfirmedAtIsNull(survey.getId());
    }

    private List<AssessmentSurveyRequest> liveOpenRequests(ApplicationSurvey survey) {
        return openRequests(survey).stream()
                .filter(r -> assessmentRepository.findByIdAndDeletedAtIsNull(r.getAssessmentId()).isPresent())
                .toList();
    }

    private Assessment findAssessment(String assessmentId) {
        return assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));
    }

    private Application findApplication(String applicationId, Authentication auth) {
        Application application = applicationRepository.findById(applicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Application not found: " + applicationId));
        if (auth != null) accessScopeService.checkApplicationAccess(auth, application);
        return application;
    }

    private ApplicationSurvey findSurvey(String applicationId, String surveyId) {
        return surveyRepository.findById(surveyId)
                .filter(s -> applicationId.equals(s.getApplicationId()))
                .orElseThrow(() -> new ResourceNotFoundException("Application survey not found: " + surveyId));
    }

    // ---------- mapping ----------

    private ApplicationSurveyDto toDto(ApplicationSurvey s, Authentication auth, boolean detail) {
        List<AssessmentSurveyRequest> requests = requestRepository.findByApplicationSurveyId(s.getId());
        Map<String, Assessment> assessments = new HashMap<>();
        for (AssessmentSurveyRequest r : requests) {
            assessmentRepository.findByIdAndDeletedAtIsNull(r.getAssessmentId())
                    .ifPresent(a -> assessments.put(a.getId(), a));
        }
        List<AssessmentSurveyRequest> live = requests.stream()
                .filter(r -> assessments.containsKey(r.getAssessmentId()))
                .toList();
        Optional<Assessment> lastRequested = live.stream()
                .filter(r -> r.getRequestedAt() != null)
                .max(Comparator.comparing(AssessmentSurveyRequest::getRequestedAt))
                .map(r -> assessments.get(r.getAssessmentId()));
        boolean templateActive = templateRepository.findById(s.getTemplateId())
                .map(SurveyTemplate::isActive)
                .orElse(false);

        return ApplicationSurveyDto.builder()
                .id(s.getId())
                .applicationId(s.getApplicationId())
                .templateId(s.getTemplateId())
                .templateName(s.getTemplateName())
                .templateActive(templateActive)
                .status(s.getStatus() != null ? s.getStatus().name() : null)
                .responses(!detail ? null : s.getResponses() == null ? List.of() : s.getResponses().stream()
                        .map(r -> SurveyResponseDto.fromEntity(r, s.isBaselineSet()))
                        .collect(Collectors.toList()))
                .changedCount(changedCount(s))
                .completedBy(s.getCompletedBy())
                .completedAt(s.getCompletedAt())
                .reopenedAt(s.getReopenedAt())
                .lastRequestedAssessmentId(lastRequested.map(Assessment::getId).orElse(null))
                .lastRequestedAssessmentName(lastRequested.map(Assessment::getName).orElse(null))
                .requests(!detail ? null : live.stream()
                        .map(r -> toRequestDto(r, s, assessments.get(r.getAssessmentId())))
                        .collect(Collectors.toList()))
                .canEdit(canEdit(s, auth))
                .createdAt(s.getCreatedAt())
                .updatedAt(s.getUpdatedAt())
                .build();
    }

    private static AssessmentSurveyRequestDto toRequestDto(AssessmentSurveyRequest r, ApplicationSurvey s,
                                                           Assessment assessment) {
        return AssessmentSurveyRequestDto.builder()
                .id(r.getId())
                .assessmentId(r.getAssessmentId())
                .assessmentName(assessment != null ? assessment.getName() : null)
                .applicationId(s.getApplicationId())
                .applicationSurveyId(s.getId())
                .templateId(s.getTemplateId())
                .templateName(s.getTemplateName())
                .surveyStatus(s.getStatus() != null ? s.getStatus().name() : null)
                .changedCount(changedCount(s))
                .requestedBy(r.getRequestedBy())
                .requestedAt(r.getRequestedAt())
                .confirmedBy(r.getConfirmedBy())
                .confirmedAt(r.getConfirmedAt())
                .build();
    }
}
