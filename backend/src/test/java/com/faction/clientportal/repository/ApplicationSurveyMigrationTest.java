package com.faction.clientportal.repository;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.SurveyFieldType;
import com.faction.clientportal.model.SurveyResponse;
import com.faction.clientportal.model.SurveyStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** The per-assessment to per-application survey data migration, and the answer search query. */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationSurveyMigrationTest extends TestContainersConfig {

    private static final String MIGRATION = "db/migration/V20261209222432__application_surveys.sql";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private ApplicationSurveyRepository surveyRepo;
    @Autowired private AssessmentSurveyRequestRepository requestRepo;

    private String appId;
    private String a1;
    private String a2;

    @BeforeEach
    void setUp() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS assessment_surveys (id varchar(255) primary key, "
                + "assessment_id varchar(255), template_id varchar(255), template_name varchar(255), status smallint, "
                + "responses jsonb, completed_by varchar(255), completed_at timestamp(6) with time zone, "
                + "created_by varchar(255), last_updated_by varchar(255), "
                + "created_at timestamp(6) with time zone, updated_at timestamp(6) with time zone)");
        jdbc.update("DELETE FROM assessment_surveys");
        jdbc.update("DELETE FROM assessment_survey_requests");
        jdbc.update("DELETE FROM application_surveys");
        assessmentRepository.deleteAll();
        applicationRepository.deleteAll();

        appId = applicationRepository.save(Application.builder().name("App One").appId("APP-1").build()).getId();
        a1 = assessmentRepository.save(Assessment.builder().applicationId(appId).name("A1").build()).getId();
        a2 = assessmentRepository.save(Assessment.builder().applicationId(appId).name("A2").build()).getId();
    }

    private void oldRow(String id, String assessmentId, int status, String completedBy, String updated, String answerJson) {
        jdbc.update("INSERT INTO assessment_surveys (id, assessment_id, template_id, template_name, status, responses, "
                        + "completed_by, completed_at, created_by, created_at, updated_at) "
                        + "VALUES (?, ?, 't1', 'Tmpl', ?, ?::jsonb, ?, ?::timestamptz, 'creator', ?::timestamptz, ?::timestamptz)",
                id, assessmentId, status, answerJson, completedBy,
                completedBy == null ? null : updated, updated, updated);
    }

    private void seedOldRows() {
        oldRow("old-1", a1, 1, "alice", "2026-01-01T00:00:00Z", "[]");
        oldRow("old-2", a2, 0, null, "2026-02-01T00:00:00Z", "[{\"questionId\":\"q\",\"answer\":\"Java\",\"order\":0}]");
        oldRow("old-3", a1, 1, "bob", "2025-12-01T00:00:00Z", "[]");
    }

    private void runMigration() throws IOException {
        jdbc.execute(new ClassPathResource(MIGRATION).getContentAsString(UTF_8));
    }

    @Test
    void migration_mergesRowsPerApplicationAndTemplate() throws IOException {
        seedOldRows();
        runMigration();

        ApplicationSurvey s = surveyRepo.findByApplicationIdAndTemplateId(appId, "t1").orElseThrow();
        assertThat(s.getId()).isEqualTo("old-2");
        assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
        assertThat(s.getResponses().get(0).getAnswer()).isEqualTo("Java");
        assertThat(s.getPreviousCompletedBy()).isEqualTo("alice");
        assertThat(s.isBaselineSet()).isFalse();
        List<AssessmentSurveyRequest> reqs = requestRepo.findByApplicationSurveyId("old-2");
        assertThat(reqs).hasSize(2);
        assertThat(reqs).filteredOn(r -> r.getAssessmentId().equals(a1)).singleElement()
                .satisfies(r -> assertThat(r.getConfirmedBy()).isEqualTo("alice"));
        assertThat(reqs).filteredOn(r -> r.getAssessmentId().equals(a2)).singleElement()
                .satisfies(r -> assertThat(r.getConfirmedAt()).isNull());
    }

    @Test
    void migration_isIdempotent() throws IOException {
        seedOldRows();
        runMigration();
        runMigration();

        assertThat(surveyRepo.findAll()).hasSize(1);
        assertThat(requestRepo.findAll()).hasSize(2);
    }

    @Test
    void migration_skipsDeletedAssessments() throws IOException {
        Assessment a = assessmentRepository.findById(a1).orElseThrow();
        a.setDeletedAt(LocalDateTime.now());
        assessmentRepository.save(a);
        oldRow("old-1", a1, 1, "alice", "2026-01-01T00:00:00Z", "[]");
        runMigration();

        assertThat(surveyRepo.findAll()).isEmpty();
        assertThat(requestRepo.findAll()).isEmpty();
    }

    @Test
    void findApplicationIdsWithAnswerLike_matchesAnswersNotQuestions() {
        surveyRepo.save(ApplicationSurvey.builder().applicationId(appId).templateId("t1").status(SurveyStatus.COMPLETE)
                .createdAt(Instant.now())
                .responses(List.of(SurveyResponse.builder().questionId("q").questionText("Tech stack")
                        .fieldType(SurveyFieldType.TEXTAREA).answer("Struts 2").order(0).build()))
                .build());

        assertThat(surveyRepo.findApplicationIdsWithAnswerLike("%struts%")).containsExactly(appId);
        assertThat(surveyRepo.findApplicationIdsWithAnswerLike("%tech stack%")).isEmpty();
    }
}
