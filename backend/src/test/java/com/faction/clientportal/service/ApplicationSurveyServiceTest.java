package com.faction.clientportal.service;

import com.faction.clientportal.dto.SurveyResponseDto;
import com.faction.clientportal.dto.UpdateApplicationSurveyRequest;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.SurveyTemplateQuestion;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Mockito tests for the application survey rules. The repositories are backed by in-memory maps so
 * multi-step scenarios (reopen, second assign, confirm) run against consistent state.
 */
@ExtendWith(MockitoExtension.class)
class ApplicationSurveyServiceTest {

    @Mock private ApplicationSurveyRepository surveyRepository;
    @Mock private AssessmentSurveyRequestRepository requestRepository;
    @Mock private AssessmentRepository assessmentRepository;
    @Mock private ApplicationRepository applicationRepository;
    @Mock private SurveyTemplateRepository templateRepository;
    @Mock private ApplicationService applicationService;
    @Mock private AccessScopeService accessScopeService;

    @InjectMocks private ApplicationSurveyService service;

    private final Map<String, ApplicationSurvey> surveys = new LinkedHashMap<>();
    private final Map<String, AssessmentSurveyRequest> requests = new LinkedHashMap<>();
    private final Map<String, Assessment> assessments = new LinkedHashMap<>();
    private final Set<String> deletedAssessments = new HashSet<>();

    private Application app1;
    private Application app2;

    @BeforeEach
    void setUp() {
        app1 = Application.builder().id("app-1").name("App One").build();
        app2 = Application.builder().id("app-2").name("App Two").build();
        addAssessment("a1", "A1", "app-1");
        addAssessment("a2", "A2", "app-1");

        SurveyTemplate template = SurveyTemplate.builder()
                .id("tpl-1").name("Architecture Review").active(true)
                .questions(new ArrayList<>(List.of(
                        SurveyTemplateQuestion.builder().id("q1").text("Language?")
                                .fieldType(SurveyFieldType.TEXTAREA).order(0).build())))
                .build();

        lenient().when(templateRepository.findById("tpl-1")).thenReturn(Optional.of(template));
        lenient().when(applicationRepository.findById("app-1")).thenReturn(Optional.of(app1));
        lenient().when(applicationRepository.findById("app-2")).thenReturn(Optional.of(app2));
        lenient().when(assessmentRepository.findByIdAndDeletedAtIsNull(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return deletedAssessments.contains(id) ? Optional.empty() : Optional.ofNullable(assessments.get(id));
        });

        lenient().when(surveyRepository.save(any(ApplicationSurvey.class))).thenAnswer(inv -> {
            ApplicationSurvey s = inv.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID().toString());
            surveys.put(s.getId(), s);
            return s;
        });
        lenient().when(surveyRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(surveys.get((String) inv.getArgument(0))));
        lenient().when(surveyRepository.findByApplicationIdAndTemplateId(anyString(), anyString())).thenAnswer(inv ->
                surveys.values().stream()
                        .filter(s -> s.getApplicationId().equals(inv.getArgument(0))
                                && s.getTemplateId().equals(inv.getArgument(1)))
                        .findFirst());
        lenient().when(surveyRepository.findByApplicationIdOrderByCreatedAtAsc(anyString())).thenAnswer(inv ->
                surveys.values().stream().filter(s -> s.getApplicationId().equals(inv.getArgument(0))).toList());
        lenient().doAnswer(inv -> surveys.remove(((ApplicationSurvey) inv.getArgument(0)).getId()))
                .when(surveyRepository).delete(any(ApplicationSurvey.class));

        lenient().when(requestRepository.save(any(AssessmentSurveyRequest.class))).thenAnswer(inv -> {
            AssessmentSurveyRequest r = inv.getArgument(0);
            if (r.getId() == null) r.setId(UUID.randomUUID().toString());
            requests.put(r.getId(), r);
            return r;
        });
        lenient().when(requestRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(requests.get((String) inv.getArgument(0))));
        lenient().when(requestRepository.findByAssessmentId(anyString())).thenAnswer(inv ->
                requests.values().stream().filter(r -> r.getAssessmentId().equals(inv.getArgument(0))).toList());
        lenient().when(requestRepository.findByApplicationSurveyId(anyString())).thenAnswer(inv ->
                requests.values().stream().filter(r -> r.getApplicationSurveyId().equals(inv.getArgument(0))).toList());
        lenient().when(requestRepository.findByApplicationSurveyIdAndConfirmedAtIsNull(anyString())).thenAnswer(inv ->
                requests.values().stream()
                        .filter(r -> r.getApplicationSurveyId().equals(inv.getArgument(0)) && r.getConfirmedAt() == null)
                        .toList());
        lenient().when(requestRepository.findByAssessmentIdAndApplicationSurveyId(anyString(), anyString())).thenAnswer(inv ->
                requests.values().stream()
                        .filter(r -> r.getAssessmentId().equals(inv.getArgument(0))
                                && r.getApplicationSurveyId().equals(inv.getArgument(1)))
                        .findFirst());
        lenient().doAnswer(inv -> requests.remove(((AssessmentSurveyRequest) inv.getArgument(0)).getId()))
                .when(requestRepository).delete(any(AssessmentSurveyRequest.class));
        lenient().doAnswer(inv -> requests.values().removeIf(r -> r.getApplicationSurveyId().equals(inv.getArgument(0))))
                .when(requestRepository).deleteByApplicationSurveyId(anyString());
    }

    // ---------- helpers ----------

    private Assessment addAssessment(String id, String name, String applicationId) {
        Assessment a = Assessment.builder().id(id).name(name).applicationId(applicationId).build();
        assessments.put(id, a);
        return a;
    }

    /** A COMPLETE survey on app-1 for tpl-1, answered "Java" and confirmed by alice. */
    private ApplicationSurvey completedSurvey() {
        ApplicationSurvey s = ApplicationSurvey.builder()
                .id("s-1").applicationId("app-1").templateId("tpl-1").templateName("Architecture Review")
                .status(SurveyStatus.COMPLETE)
                .responses(new ArrayList<>(List.of(SurveyResponse.builder()
                        .questionId("q1").questionText("Language?").fieldType(SurveyFieldType.TEXTAREA)
                        .answer("Java").order(0).build())))
                .completedBy("alice").completedAt(Instant.parse("2026-01-01T00:00:00Z"))
                .createdAt(Instant.now()).updatedAt(Instant.now())
                .build();
        surveys.put(s.getId(), s);
        return s;
    }

    private ApplicationSurvey surveyWith(boolean baselineSet, String answer, String previousAnswer) {
        return ApplicationSurvey.builder()
                .baselineSet(baselineSet)
                .responses(List.of(SurveyResponse.builder().questionId("q1").answer(answer)
                        .previousAnswer(previousAnswer).build()))
                .build();
    }

    private AssessmentSurveyRequest requestFor(String assessmentId) {
        return requests.values().stream().filter(r -> r.getAssessmentId().equals(assessmentId)).findFirst().orElseThrow();
    }

    private UpdateApplicationSurveyRequest answer(String text, Boolean complete) {
        UpdateApplicationSurveyRequest req = new UpdateApplicationSurveyRequest();
        if (text != null) {
            req.setResponses(List.of(SurveyResponseDto.builder().questionId("q1").answer(text).build()));
        }
        req.setComplete(complete);
        return req;
    }

    private static Authentication auth(String... authorities) {
        return new TestingAuthenticationToken("someone", null, authorities);
    }

    // ---------- assign ----------

    @Test
    void assign_noSurvey_createsBlankSurveyRequestAndAssignedMessage() {
        var dto = service.assign("a1", "tpl-1", "sam", null);

        assertThat(surveys).hasSize(1);
        ApplicationSurvey s = surveys.values().iterator().next();
        assertThat(s.getApplicationId()).isEqualTo("app-1");
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(s.getResponses()).hasSize(1).allSatisfy(r -> assertThat(r.getAnswer()).isNull());
        assertThat(s.isBaselineSet()).isFalse();
        assertThat(requests).hasSize(1);
        assertThat(dto.getApplicationSurveyId()).isEqualTo(s.getId());
        assertThat(dto.getAssessmentId()).isEqualTo("a1");
        verify(applicationService).addSystemComment(eq("app-1"), eq(
                "**Survey assigned**: \"Architecture Review\" was added to assessment \"A1\" by {actor}. "
                        + "[Complete the survey](/applications/app-1/edit?tab=surveys&survey=" + s.getId() + ")"),
                eq("sam"));
    }

    @Test
    void assign_completeSurvey_reopensWithBaseline() {
        completedSurvey();

        service.assign("a1", "tpl-1", "sam", null);

        ApplicationSurvey s = surveys.get("s-1");
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(s.getResponses().get(0).getPreviousAnswer()).isEqualTo("Java");
        assertThat(s.getResponses().get(0).getAnswer()).isEqualTo("Java");
        assertThat(s.isBaselineSet()).isTrue();
        assertThat(s.getReopenedAt()).isNotNull();
        assertThat(s.getCompletedBy()).isNull();
        assertThat(s.getCompletedAt()).isNull();
        assertThat(s.getPreviousCompletedBy()).isEqualTo("alice");
        assertThat(s.getPreviousCompletedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        verify(applicationService).addSystemComment(eq("app-1"), eq(
                "**Survey review requested**: \"Architecture Review\" needs review for assessment \"A1\". "
                        + "Please confirm the answers are still accurate. "
                        + "[Review the survey](/applications/app-1/edit?tab=surveys&survey=s-1)"),
                eq("sam"));
    }

    @Test
    void assignWhileOpen_keepsBaseline_andOneCompletionConfirmsBoth() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer("Kotlin", null), "owner", null);

        service.assign("a2", "tpl-1", "sam", null);

        ApplicationSurvey s = surveys.get("s-1");
        assertThat(s.getResponses().get(0).getPreviousAnswer()).isEqualTo("Java");
        assertThat(s.getResponses().get(0).getAnswer()).isEqualTo("Kotlin");
        verify(applicationService, times(2)).addSystemComment(eq("app-1"), startsWith("**Survey review requested**"), eq("sam"));

        var dto = service.update("app-1", "s-1", answer(null, true), "owner", null);

        assertThat(dto.getStatus()).isEqualTo("COMPLETE");
        assertThat(s.getCompletedBy()).isEqualTo("owner");
        assertThat(requestFor("a1").getConfirmedBy()).isEqualTo("owner");
        assertThat(requestFor("a2").getConfirmedBy()).isEqualTo("owner");
        assertThat(requestFor("a2").getConfirmedAt()).isNotNull();
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(applicationService).addSystemComment(eq("app-1"), text.capture(), eq("owner"));
        assertThat(text.getValue())
                .startsWith("**Survey completed**: \"Architecture Review\" was confirmed by {actor} for ")
                .contains("\"A1\"").contains("\"A2\"").endsWith(".");
    }

    @Test
    void assign_sameTemplateTwiceOnOneAssessment_isIdempotent() {
        var first = service.assign("a1", "tpl-1", "sam", null);
        var second = service.assign("a1", "tpl-1", "sam", null);

        assertThat(requests).hasSize(1);
        assertThat(second.getId()).isEqualTo(first.getId());
        verify(applicationService, times(1)).addSystemComment(any(), any(), any());
    }

    @Test
    void complete_withNoOpenRequest_dropsTheForPart() {
        ApplicationSurvey s = completedSurvey();
        s.setStatus(SurveyStatus.INCOMPLETE);

        service.update("app-1", "s-1", answer(null, true), "owner", null);

        verify(applicationService).addSystemComment("app-1",
                "**Survey completed**: \"Architecture Review\" was confirmed by {actor}.", "owner");
    }

    @Test
    void markIncomplete_clearsCompletionButKeepsRequestsAndBaseline() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer(null, true), "owner", null);

        service.update("app-1", "s-1", answer(null, false), "owner", null);

        ApplicationSurvey s = surveys.get("s-1");
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(s.getCompletedBy()).isNull();
        assertThat(s.getCompletedAt()).isNull();
        assertThat(s.isBaselineSet()).isTrue();
        assertThat(s.getResponses().get(0).getPreviousAnswer()).isEqualTo("Java");
        assertThat(requestFor("a1").getConfirmedBy()).isEqualTo("owner");
    }

    @Test
    void assign_againAfterConfirmed_isNoOp() {
        var first = service.assign("a1", "tpl-1", "sam", null);
        String surveyId = first.getApplicationSurveyId();
        service.update("app-1", surveyId, answer("Java", true), "owner", null);
        ApplicationSurvey s = surveys.get(surveyId);
        String previousAnswer = s.getResponses().get(0).getPreviousAnswer();
        Instant reopenedAt = s.getReopenedAt();

        var again = service.assign("a1", "tpl-1", "sam", null);

        assertThat(again.getId()).isEqualTo(first.getId());
        assertThat(requests).hasSize(1);
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        assertThat(s.getCompletedBy()).isEqualTo("owner");
        assertThat(s.getResponses().get(0).getPreviousAnswer()).isEqualTo(previousAnswer);
        assertThat(s.getReopenedAt()).isEqualTo(reopenedAt);
        verify(applicationService, times(1)).addSystemComment(eq("app-1"), startsWith("**Survey assigned**"), eq("sam"));
        verify(applicationService, never()).addSystemComment(eq("app-1"), startsWith("**Survey review requested**"), any());
    }

    @Test
    void restoreIfIdle_afterConfirmAndManualIncomplete_leavesOpen() {
        completedSurvey();
        var req = service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer(null, true), "owner", null);
        assertThat(surveys.get("s-1").getReopenedAt()).isNull();
        service.update("app-1", "s-1", answer(null, false), "owner", null);

        service.removeFromAssessment("a1", req.getId(), null);

        ApplicationSurvey s = surveys.get("s-1");
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(s.getCompletedBy()).isNull();
    }

    // ---------- changedCount ----------

    @Test
    void filledBlank_countsAsChanged() {
        assertThat(ApplicationSurveyService.changedCount(surveyWith(true, "x", null))).isEqualTo(1);
    }

    @Test
    void neverReopened_hasNoChanges() {
        assertThat(ApplicationSurveyService.changedCount(surveyWith(false, "x", "y"))).isZero();
    }

    @Test
    void whitespaceOnlyAnswer_equalsBlank() {
        assertThat(ApplicationSurveyService.changedCount(surveyWith(true, "  ", null))).isZero();
    }

    @Test
    void responseDto_marksChangedAnswers() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer("Kotlin", null), "owner", null);

        var dto = service.get("app-1", "s-1", null);

        assertThat(dto.getChangedCount()).isEqualTo(1);
        assertThat(dto.getResponses().get(0).isChanged()).isTrue();
        assertThat(dto.getResponses().get(0).getPreviousAnswer()).isEqualTo("Java");
        assertThat(dto.getRequests()).hasSize(1);
        assertThat(dto.getLastRequestedAssessmentName()).isEqualTo("A1");
        assertThat(dto.isCanEdit()).isTrue();
    }

    // ---------- remove / restore ----------

    @Test
    void remove_unchangedAndNoOtherOpenRequest_restoresCompletion() {
        completedSurvey();
        var req = service.assign("a1", "tpl-1", "sam", null);

        service.removeFromAssessment("a1", req.getId(), null);

        ApplicationSurvey s = surveys.get("s-1");
        assertThat(requests).isEmpty();
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        assertThat(s.getCompletedBy()).isEqualTo("alice");
        assertThat(s.getCompletedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void remove_withChangedAnswer_leavesOpen() {
        completedSurvey();
        var req = service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer("Kotlin", null), "owner", null);

        service.removeFromAssessment("a1", req.getId(), null);

        assertThat(surveys.get("s-1").getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(surveys.get("s-1").getCompletedBy()).isNull();
    }

    @Test
    void remove_otherOpenRequestRemains_leavesOpen() {
        completedSurvey();
        var req = service.assign("a1", "tpl-1", "sam", null);
        service.assign("a2", "tpl-1", "sam", null);

        service.removeFromAssessment("a1", req.getId(), null);

        assertThat(surveys.get("s-1").getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(requests).hasSize(1);
    }

    @Test
    void remove_requestOfAnotherAssessment_throwsNotFound() {
        completedSurvey();
        var req = service.assign("a1", "tpl-1", "sam", null);

        assertThatThrownBy(() -> service.removeFromAssessment("a2", req.getId(), null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(requests).hasSize(1);
    }

    @Test
    void onAssessmentDeleted_restoresIdleSurvey() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        deletedAssessments.add("a1");

        service.onAssessmentDeleted("a1");

        assertThat(surveys.get("s-1").getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        assertThat(surveys.get("s-1").getCompletedBy()).isEqualTo("alice");
        assertThat(requests).hasSize(1); // kept, ignored because the assessment is soft-deleted
    }

    @Test
    void onAssessmentApplicationChanged_movesRequestToNewApplicationsSurvey() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        assessments.get("a1").setApplicationId("app-2");

        service.onAssessmentApplicationChanged("a1", "app-1", "sam");

        ApplicationSurvey old = surveys.get("s-1");
        assertThat(old.getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        assertThat(old.getCompletedBy()).isEqualTo("alice");
        ApplicationSurvey moved = surveys.values().stream()
                .filter(s -> s.getApplicationId().equals("app-2")).findFirst().orElseThrow();
        assertThat(moved.getTemplateId()).isEqualTo("tpl-1");
        assertThat(requests.values()).singleElement()
                .satisfies(r -> {
                    assertThat(r.getAssessmentId()).isEqualTo("a1");
                    assertThat(r.getApplicationSurveyId()).isEqualTo(moved.getId());
                });
        verify(applicationService).addSystemComment(eq("app-2"), startsWith("**Survey assigned**"), eq("sam"));
    }

    // ---------- response merge ----------

    @Test
    void update_partialPayload_keepsOtherQuestionsAndTheirBaseline() {
        ApplicationSurvey s = completedSurvey();
        s.setBaselineSet(true);
        s.getResponses().get(0).setPreviousAnswer("Java");
        s.getResponses().add(SurveyResponse.builder().questionId("q2").questionText("Framework?")
                .fieldType(SurveyFieldType.TEXTAREA).answer("Spring").previousAnswer("Spring").order(1).build());

        UpdateApplicationSurveyRequest req = new UpdateApplicationSurveyRequest();
        req.setResponses(List.of(SurveyResponseDto.builder().questionId("q1").answer("Kotlin")
                .questionText("Tampered?").fieldType("YES_NO").previousAnswer("Tampered")
                .dropdownOptions(List.of("x")).order(9).build()));
        service.update("app-1", "s-1", req, "owner", null);

        List<SurveyResponse> responses = surveys.get("s-1").getResponses();
        assertThat(responses).hasSize(2);
        SurveyResponse q1 = responses.get(0);
        assertThat(q1.getQuestionId()).isEqualTo("q1");
        assertThat(q1.getAnswer()).isEqualTo("Kotlin");
        assertThat(q1.getQuestionText()).isEqualTo("Language?");
        assertThat(q1.getFieldType()).isEqualTo(SurveyFieldType.TEXTAREA);
        assertThat(q1.getDropdownOptions()).isNull();
        assertThat(q1.getPreviousAnswer()).isEqualTo("Java");
        assertThat(q1.getOrder()).isZero();
        SurveyResponse q2 = responses.get(1);
        assertThat(q2.getQuestionId()).isEqualTo("q2");
        assertThat(q2.getAnswer()).isEqualTo("Spring");
        assertThat(q2.getPreviousAnswer()).isEqualTo("Spring");
    }

    @Test
    void update_unknownQuestionId_isIgnored() {
        completedSurvey();

        UpdateApplicationSurveyRequest req = new UpdateApplicationSurveyRequest();
        req.setResponses(List.of(
                SurveyResponseDto.builder().questionId("q-unknown").questionText("Injected?")
                        .fieldType("TEXTAREA").answer("Injected").build(),
                SurveyResponseDto.builder().questionId("q1").answer("Go").build()));
        service.update("app-1", "s-1", req, "owner", null);

        List<SurveyResponse> responses = surveys.get("s-1").getResponses();
        assertThat(responses).singleElement().satisfies(r -> {
            assertThat(r.getQuestionId()).isEqualTo("q1");
            assertThat(r.getAnswer()).isEqualTo("Go");
        });
    }

    // ---------- access ----------

    @Test
    void update_withoutEditRight_throwsAccessDenied() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        Authentication tester = auth("assessments:edit:assigned");
        when(accessScopeService.currentUser(tester))
                .thenReturn(Optional.of(User.builder().id("u-1").isInternal(true).build()));
        doThrow(new AccessDeniedException("Access denied"))
                .when(accessScopeService).checkAssessmentEditAccess(eq(tester), any(Assessment.class));

        assertThatThrownBy(() -> service.update("app-1", "s-1", answer("Kotlin", null), "tester", tester))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(surveys.get("s-1").getResponses().get(0).getAnswer()).isEqualTo("Java");
    }

    @Test
    void canEdit_externalOwnerWithSurveyComplete_true() {
        ApplicationSurvey s = completedSurvey();
        Authentication owner = auth("survey:complete", "applications:read:owned");
        when(accessScopeService.currentUser(owner))
                .thenReturn(Optional.of(User.builder().id("u-2").isInternal(false).build()));

        assertThat(service.canEdit(s, owner)).isTrue();
        verify(accessScopeService).checkApplicationAccess(owner, app1);
    }

    @Test
    void canEdit_externalWithoutApplicationAccess_false() {
        ApplicationSurvey s = completedSurvey();
        Authentication other = auth("survey:complete", "applications:read:owned");
        when(accessScopeService.currentUser(other))
                .thenReturn(Optional.of(User.builder().id("u-3").isInternal(false).build()));
        doThrow(new AccessDeniedException("Access denied")).when(accessScopeService).checkApplicationAccess(other, app1);

        assertThat(service.canEdit(s, other)).isFalse();
    }

    @Test
    void canEdit_externalWithSurveyCompleteButNoOwnedOrOrgScope_false() {
        // checkApplicationAccess lets callers without an :owned/:org authority straight through, so
        // canEdit must demand that scope itself.
        ApplicationSurvey s = completedSurvey();
        Authentication external = auth("survey:complete");
        when(accessScopeService.currentUser(external))
                .thenReturn(Optional.of(User.builder().id("u-4").isInternal(false).build()));

        assertThat(service.canEdit(s, external)).isFalse();
    }

    @Test
    void canEdit_externalOrgScopeWithSurveyComplete_true() {
        ApplicationSurvey s = completedSurvey();
        Authentication orgUser = auth("survey:complete", "applications:read:org");
        when(accessScopeService.currentUser(orgUser))
                .thenReturn(Optional.of(User.builder().id("u-5").isInternal(false).build()));

        assertThat(service.canEdit(s, orgUser)).isTrue();
        verify(accessScopeService).checkApplicationAccess(orgUser, app1);
    }

    @Test
    void canEdit_staffWithEditOnAssessmentWithOpenRequest_true() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        Authentication tester = auth("assessments:edit:assigned", "survey:complete");
        when(accessScopeService.currentUser(tester))
                .thenReturn(Optional.of(User.builder().id("u-1").isInternal(true).build()));

        assertThat(service.canEdit(surveys.get("s-1"), tester)).isTrue();
        verify(accessScopeService).checkAssessmentEditAccess(tester, assessments.get("a1"));
    }

    @Test
    void canEdit_staffWhenOnlyRequestIsConfirmed_false() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);
        service.update("app-1", "s-1", answer(null, true), "owner", null);
        Authentication tester = auth("assessments:edit:assigned");
        when(accessScopeService.currentUser(tester))
                .thenReturn(Optional.of(User.builder().id("u-1").isInternal(true).build()));

        assertThat(service.canEdit(surveys.get("s-1"), tester)).isFalse();
    }

    @Test
    void canEdit_superAdmin_true() {
        assertThat(service.canEdit(completedSurvey(), auth("super_admin"))).isTrue();
    }

    @Test
    void get_surveyOfAnotherApplication_throwsNotFound() {
        completedSurvey();
        assertThatThrownBy(() -> service.get("app-2", "s-1", null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getForApplication_omitsResponses() {
        completedSurvey();
        var list = service.getForApplication("app-1", null);
        assertThat(list).singleElement().satisfies(d -> {
            assertThat(d.getResponses()).isNull();
            assertThat(d.isTemplateActive()).isTrue();
            assertThat(d.getCompletedBy()).isEqualTo("alice");
        });
    }

    @Test
    void delete_removesRequestsThenSurvey() {
        completedSurvey();
        service.assign("a1", "tpl-1", "sam", null);

        service.delete("app-1", "s-1", null);

        assertThat(surveys).isEmpty();
        assertThat(requests).isEmpty();
        InOrder order = inOrder(requestRepository, surveyRepository);
        order.verify(requestRepository).deleteByApplicationSurveyId("s-1");
        order.verify(surveyRepository).delete(any(ApplicationSurvey.class));
        verify(applicationService, never()).addSystemComment(eq("app-1"), startsWith("**Survey completed**"), any());
    }
}
