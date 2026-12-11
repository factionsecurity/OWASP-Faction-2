package com.faction.clientportal.service;

import com.faction.clientportal.dto.SurveyImportRequest;
import com.faction.clientportal.dto.SurveyImportResultDto;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.SurveyTemplateQuestion;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Mockito tests for the questionnaire import rules, repositories backed by in-memory maps. */
@ExtendWith(MockitoExtension.class)
class ApplicationSurveyImportServiceTest {

    @Mock private ApplicationRepository applicationRepository;
    @Mock private ApplicationSurveyRepository surveyRepository;
    @Mock private SurveyTemplateRepository templateRepository;

    @InjectMocks private ApplicationSurveyImportService service;

    private final List<Application> applications = new ArrayList<>();
    private final Map<String, SurveyTemplate> templates = new LinkedHashMap<>();
    private final Map<String, ApplicationSurvey> surveys = new LinkedHashMap<>();

    private Application app;

    @BeforeEach
    void setUp() {
        app = Application.builder().id("app-1").appId("APP-001").name("Example App").build();
        applications.add(app);

        lenient().when(applicationRepository.findAllByAppIdIgnoreCase(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return applications.stream().filter(a -> a.getAppId().equalsIgnoreCase(id)).toList();
        });
        lenient().when(templateRepository.findByNameIgnoreCaseOrderByCreatedAtAsc(anyString())).thenAnswer(inv -> {
            String name = inv.getArgument(0);
            return templates.values().stream().filter(t -> t.getName().equalsIgnoreCase(name)).toList();
        });
        lenient().when(templateRepository.save(any(SurveyTemplate.class))).thenAnswer(inv -> {
            SurveyTemplate t = inv.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID().toString());
            templates.put(t.getId(), t);
            return t;
        });
        lenient().when(surveyRepository.findByApplicationIdAndTemplateId(anyString(), anyString())).thenAnswer(inv ->
                surveys.values().stream()
                        .filter(s -> s.getApplicationId().equals(inv.getArgument(0))
                                && s.getTemplateId().equals(inv.getArgument(1)))
                        .findFirst());
        lenient().when(surveyRepository.save(any(ApplicationSurvey.class))).thenAnswer(inv -> {
            ApplicationSurvey s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID().toString());
            surveys.put(s.getId(), s);
            return s;
        });
    }

    private static SurveyImportRequest request(String... questionAnswerPairs) {
        List<SurveyImportRequest.Answer> answers = new ArrayList<>();
        for (int i = 0; i + 1 < questionAnswerPairs.length; i += 2) {
            answers.add(new SurveyImportRequest.Answer(questionAnswerPairs[i], questionAnswerPairs[i + 1]));
        }
        return SurveyImportRequest.builder().templateName("Scoping Questionnaire").appId("APP-001").answers(answers).build();
    }

    private SurveyImportResultDto run(SurveyImportRequest req) {
        return service.importAnswers(req, false, "importer", null);
    }

    private ApplicationSurvey onlySurvey() {
        assertThat(surveys).hasSize(1);
        return surveys.values().iterator().next();
    }

    private static String answer(ApplicationSurvey s, String question) {
        return s.getResponses().stream().filter(r -> r.getQuestionText().equals(question))
                .findFirst().orElseThrow().getAnswer();
    }

    private SurveyTemplate saveTemplate(SurveyTemplateQuestion... questions) {
        SurveyTemplate t = SurveyTemplate.builder().id("tpl-1").name("Scoping Questionnaire").active(true)
                .questions(new ArrayList<>(List.of(questions))).createdAt(Instant.now()).build();
        templates.put(t.getId(), t);
        return t;
    }

    @Test
    void createsTemplateAndCompletedSurvey() {
        SurveyImportResultDto result = run(request("Application", "APP-001: Example App", "Tier", "2"));

        assertThat(result.getAction()).isEqualTo("CREATED");
        assertThat(result.getTemplateAction()).isEqualTo("CREATED");
        assertThat(result.getApplicationName()).isEqualTo("Example App");
        SurveyTemplate template = templates.values().iterator().next();
        assertThat(template.isActive()).isTrue();
        assertThat(template.getQuestions()).extracting(SurveyTemplateQuestion::getText).containsExactly("Application", "Tier");
        assertThat(template.getQuestions()).allMatch(q -> q.getFieldType() == SurveyFieldType.TEXTAREA);

        ApplicationSurvey survey = onlySurvey();
        assertThat(result.getSurveyId()).isEqualTo(survey.getId());
        assertThat(survey.getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        assertThat(survey.getCompletedBy()).isEqualTo("Imported");
        assertThat(survey.getCompletedAt()).isNull();
        assertThat(survey.isBaselineSet()).isTrue();
        assertThat(ApplicationSurveyService.changedCount(survey)).isZero();
        assertThat(answer(survey, "Tier")).isEqualTo("2");
    }

    @Test
    void rerun_isIdempotent() {
        run(request("Application", "APP-001: Example App", "Tier", "2"));
        ApplicationSurvey first = onlySurvey();
        List<String> firstAnswers = first.getResponses().stream().map(SurveyResponse::getAnswer).toList();

        SurveyImportResultDto again = run(request("Application", "APP-001: Example App", "Tier", "2"));

        assertThat(again.getAction()).isEqualTo("UPDATED");
        assertThat(again.getTemplateAction()).isEqualTo("UNCHANGED");
        assertThat(templates).hasSize(1);
        assertThat(onlySurvey().getResponses().stream().map(SurveyResponse::getAnswer).toList()).isEqualTo(firstAnswers);
    }

    @Test
    void newColumn_isAppendedToTemplateAndSurvey() {
        run(request("Application", "A"));
        SurveyImportResultDto result = run(request("Application", "A", "Owner", "Pat"));

        assertThat(result.getTemplateAction()).isEqualTo("UPDATED");
        SurveyTemplate template = templates.values().iterator().next();
        assertThat(template.getQuestions()).extracting(SurveyTemplateQuestion::getText).containsExactly("Application", "Owner");
        assertThat(template.getQuestions()).extracting(SurveyTemplateQuestion::getOrder).containsExactly(0, 1);
        ApplicationSurvey survey = onlySurvey();
        assertThat(survey.getResponses()).extracting(SurveyResponse::getQuestionText).containsExactly("Application", "Owner");
        assertThat(answer(survey, "Owner")).isEqualTo("Pat");
    }

    @Test
    void questionMatch_isCaseInsensitiveAndTrimmed_existingQuestionsUntouched() {
        saveTemplate(SurveyTemplateQuestion.builder().id("q1").text("Product Line").fieldType(SurveyFieldType.TEXTAREA).order(0).build());

        SurveyImportResultDto result = run(request("  product LINE ", "Payments"));

        assertThat(result.getTemplateAction()).isEqualTo("UNCHANGED");
        assertThat(templates.get("tpl-1").getQuestions()).hasSize(1);
        assertThat(templates.get("tpl-1").getQuestions().get(0).getText()).isEqualTo("Product Line");
        assertThat(answer(onlySurvey(), "Product Line")).isEqualTo("Payments");
    }

    @Test
    void dropdownAndYesNo_matchCanonicalSpelling_orBlankWithWarning() {
        saveTemplate(
                SurveyTemplateQuestion.builder().id("q1").text("Tier").fieldType(SurveyFieldType.DROPDOWN)
                        .dropdownOptions(List.of("Tier 1", "Tier 2")).order(0).build(),
                SurveyTemplateQuestion.builder().id("q2").text("Internet facing").fieldType(SurveyFieldType.YES_NO).order(1).build(),
                SurveyTemplateQuestion.builder().id("q3").text("PCI").fieldType(SurveyFieldType.YES_NO).order(2).build());

        SurveyImportResultDto result = run(request("Tier", "tier 2", "Internet facing", "YES", "PCI", "maybe"));

        ApplicationSurvey survey = onlySurvey();
        assertThat(answer(survey, "Tier")).isEqualTo("Tier 2");
        assertThat(answer(survey, "Internet facing")).isEqualTo("Yes");
        assertThat(answer(survey, "PCI")).isNull();
        assertThat(result.getWarnings()).hasSize(1);
        assertThat(result.getWarnings().get(0)).contains("PCI").contains("maybe");
    }

    @Test
    void openSurvey_staysOpen_andKeepsUnimportedAnswers() {
        saveTemplate(
                SurveyTemplateQuestion.builder().id("q1").text("Owner").fieldType(SurveyFieldType.TEXTAREA).order(0).build(),
                SurveyTemplateQuestion.builder().id("q2").text("Notes").fieldType(SurveyFieldType.TEXTAREA).order(1).build());
        surveys.put("s1", ApplicationSurvey.builder().id("s1").applicationId("app-1").templateId("tpl-1")
                .templateName("Scoping Questionnaire").status(SurveyStatus.INCOMPLETE).baselineSet(true)
                .reopenedAt(Instant.now())
                .responses(new ArrayList<>(List.of(
                        SurveyResponse.builder().questionId("q1").questionText("Owner").fieldType(SurveyFieldType.TEXTAREA)
                                .answer("Old").previousAnswer("Old").order(0).build(),
                        SurveyResponse.builder().questionId("q2").questionText("Notes").fieldType(SurveyFieldType.TEXTAREA)
                                .answer("Keep me").previousAnswer("Keep me").order(1).build())))
                .build());

        SurveyImportResultDto result = run(request("Owner", "New"));

        assertThat(result.getAction()).isEqualTo("UPDATED");
        ApplicationSurvey survey = onlySurvey();
        assertThat(survey.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(survey.getCompletedBy()).isNull();
        assertThat(answer(survey, "Owner")).isEqualTo("New");
        assertThat(answer(survey, "Notes")).isEqualTo("Keep me");
        assertThat(ApplicationSurveyService.changedCount(survey)).isZero();
    }

    @Test
    void completedSurvey_keepsStampWithoutDate_replacesItWithDate() {
        saveTemplate(SurveyTemplateQuestion.builder().id("q1").text("Owner").fieldType(SurveyFieldType.TEXTAREA).order(0).build());
        Instant original = Instant.parse("2024-01-01T00:00:00Z");
        surveys.put("s1", ApplicationSurvey.builder().id("s1").applicationId("app-1").templateId("tpl-1")
                .templateName("Scoping Questionnaire").status(SurveyStatus.COMPLETE).completedBy("alice").completedAt(original)
                .responses(new ArrayList<>()).build());

        run(request("Owner", "Pat"));
        assertThat(onlySurvey().getCompletedBy()).isEqualTo("alice");
        assertThat(onlySurvey().getCompletedAt()).isEqualTo(original);

        Instant given = Instant.parse("2025-03-08T00:00:00Z");
        SurveyImportRequest dated = request("Owner", "Pat");
        dated.setCompletedAt(given);
        run(dated);
        assertThat(onlySurvey().getCompletedBy()).isEqualTo("Imported");
        assertThat(onlySurvey().getCompletedAt()).isEqualTo(given);
    }

    @Test
    void dryRun_savesNothing_andLeavesExistingEntitiesUntouched() {
        SurveyTemplate template = saveTemplate(
                SurveyTemplateQuestion.builder().id("q1").text("Owner").fieldType(SurveyFieldType.TEXTAREA).order(0).build());
        surveys.put("s1", ApplicationSurvey.builder().id("s1").applicationId("app-1").templateId("tpl-1")
                .templateName("Scoping Questionnaire").status(SurveyStatus.COMPLETE)
                .responses(new ArrayList<>(List.of(SurveyResponse.builder().questionId("q1").questionText("Owner")
                        .fieldType(SurveyFieldType.TEXTAREA).answer("Old").order(0).build())))
                .build());

        SurveyImportResultDto result = service.importAnswers(request("Owner", "New", "Tier", "2"), true, "importer", null);

        assertThat(result.isDryRun()).isTrue();
        assertThat(result.getAction()).isEqualTo("UPDATED");
        assertThat(result.getTemplateAction()).isEqualTo("UPDATED");
        assertThat(template.getQuestions()).hasSize(1);
        assertThat(answer(surveys.get("s1"), "Owner")).isEqualTo("Old");
        verify(templateRepository, never()).save(any());
        verify(surveyRepository, never()).save(any());
    }

    @Test
    void notSetAndBlank_storedAsNoAnswer_andDuplicateQuestionLastWins() {
        run(request("Owner", " -Not Set-", "Tier", "   ", "Region", "EU", "region", "US"));

        ApplicationSurvey survey = onlySurvey();
        assertThat(answer(survey, "Owner")).isNull();
        assertThat(answer(survey, "Tier")).isNull();
        assertThat(answer(survey, "Region")).isEqualTo("US");
        assertThat(survey.getResponses()).hasSize(3);
    }

    @Test
    void unknownOrDeletedApplication_404WithAppId() {
        assertThatThrownBy(() -> run(SurveyImportRequest.builder().templateName("T").appId("99999").build()))
                .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("99999");

        app.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> run(request("Owner", "x")))
                .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("APP-001");
    }

    @Test
    void blankTemplateOrAppId_isBadRequest() {
        assertThatThrownBy(() -> run(SurveyImportRequest.builder().templateName(" ").appId("APP-001").build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(SurveyImportRequest.builder().templateName("T").appId("").build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void creatingTemplate_needsSurveyCreate() {
        Authentication editOnly = new TestingAuthenticationToken("ed", null, "survey:edit");
        assertThatThrownBy(() -> service.importAnswers(request("Owner", "x"), false, "ed", editOnly))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(templates).isEmpty();

        saveTemplate(SurveyTemplateQuestion.builder().id("q1").text("Owner").fieldType(SurveyFieldType.TEXTAREA).order(0).build());
        assertThat(service.importAnswers(request("Owner", "x"), false, "ed", editOnly).getAction()).isEqualTo("CREATED");
    }
}
