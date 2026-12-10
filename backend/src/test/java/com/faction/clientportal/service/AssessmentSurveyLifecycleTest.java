package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.UpdateApplicationSurveyRequest;
import com.faction.clientportal.dto.UpdateAssessmentRequest;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.SurveyTemplateQuestion;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.SurveyTemplateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Moving or deleting an assessment keeps the application surveys it requested consistent (real wiring). */
@SpringBootTest
@ActiveProfiles("test")
class AssessmentSurveyLifecycleTest extends TestContainersConfig {

    @Autowired private AssessmentService assessmentService;
    @Autowired private ApplicationSurveyService surveyService;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private ApplicationSurveyRepository surveyRepository;
    @Autowired private AssessmentSurveyRequestRepository requestRepository;
    @Autowired private SurveyTemplateRepository templateRepository;

    private String app1;
    private String app2;
    private String templateId;
    private String earlier;
    private String subject;

    @BeforeEach
    void setUp() {
        requestRepository.deleteAll();
        surveyRepository.deleteAll();
        assessmentRepository.deleteAll();
        templateRepository.deleteAll();
        applicationRepository.deleteAll();

        app1 = applicationRepository.save(Application.builder().name("App One").build()).getId();
        app2 = applicationRepository.save(Application.builder().name("App Two").build()).getId();
        templateId = templateRepository.save(SurveyTemplate.builder().name("Architecture Review").active(true)
                .questions(new ArrayList<>(List.of(SurveyTemplateQuestion.builder().id("q1").text("Language?")
                        .fieldType(SurveyFieldType.TEXTAREA).order(0).build())))
                .build()).getId();

        // An earlier assessment completes the survey; the subject assessment then reopens it.
        earlier = assessment("Earlier", app1);
        surveyService.assign(earlier, templateId, "tester", null);
        ApplicationSurvey survey = surveyRepository.findByApplicationIdAndTemplateId(app1, templateId).orElseThrow();
        UpdateApplicationSurveyRequest complete = new UpdateApplicationSurveyRequest();
        complete.setComplete(true);
        surveyService.update(app1, survey.getId(), complete, "tester", null);
        subject = assessment("Subject", app1);
        surveyService.assign(subject, templateId, "tester", null);
        assertThat(survey(app1).getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
    }

    @Test
    void movingAssessmentToAnotherApplication_movesItsSurveyRequests() {
        UpdateAssessmentRequest move = new UpdateAssessmentRequest();
        move.setApplicationId(app2);

        assessmentService.updateAssessment(subject, move, "tester");

        assertThat(survey(app1).getStatus()).isEqualTo(SurveyStatus.COMPLETE);
        ApplicationSurvey moved = survey(app2);
        assertThat(moved.getTemplateId()).isEqualTo(templateId);
        assertThat(requestRepository.findByAssessmentIdAndApplicationSurveyId(subject, moved.getId())).isPresent();
        assertThat(requestRepository.findByAssessmentId(subject)).hasSize(1);
    }

    @Test
    void updateWithoutApplicationChange_leavesRequestsAlone() {
        UpdateAssessmentRequest rename = new UpdateAssessmentRequest();
        rename.setName("Renamed");
        UpdateAssessmentRequest same = new UpdateAssessmentRequest();
        same.setApplicationId(app1);

        assessmentService.updateAssessment(subject, rename, "tester");
        assessmentService.updateAssessment(subject, same, "tester");

        assertThat(survey(app1).getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(surveyRepository.findByApplicationIdAndTemplateId(app2, templateId)).isEmpty();
        assertThat(requestRepository.findByAssessmentId(subject)).hasSize(1);
    }

    @Test
    void deletingAssessment_restoresIdleSurvey() {
        assessmentService.deleteAssessment(subject, "tester");

        assertThat(survey(app1).getStatus()).isEqualTo(SurveyStatus.COMPLETE);
    }

    @Test
    void failingSurveyHookOnMove_rollsTheAssessmentMoveBack() {
        // With the template gone the hook cannot re-create the survey on the new application and throws.
        templateRepository.deleteAll();
        UpdateAssessmentRequest move = new UpdateAssessmentRequest();
        move.setApplicationId(app2);

        assertThatThrownBy(() -> assessmentService.updateAssessment(subject, move, "tester"))
                .isInstanceOf(RuntimeException.class);

        // The assessment save and the hook are one transaction: nothing of the move survives.
        assertThat(assessmentRepository.findById(subject).orElseThrow().getApplicationId()).isEqualTo(app1);
        assertThat(requestRepository.findByAssessmentId(subject)).hasSize(1);
        assertThat(survey(app1).getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
    }

    private ApplicationSurvey survey(String applicationId) {
        return surveyRepository.findByApplicationIdAndTemplateId(applicationId, templateId).orElseThrow();
    }

    private String assessment(String name, String applicationId) {
        return assessmentRepository.save(Assessment.builder()
                .name(name).assessmentTypeId("t").status("Testing").applicationId(applicationId)
                .createdAt(LocalDateTime.now()).build()).getId();
    }
}
