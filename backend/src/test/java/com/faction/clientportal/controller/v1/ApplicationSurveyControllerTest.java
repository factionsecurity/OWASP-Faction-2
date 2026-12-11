package com.faction.clientportal.controller.v1;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.*;
import com.faction.clientportal.repository.*;
import com.faction.clientportal.service.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApplicationSurveyControllerTest extends TestContainersConfig {

    @Autowired private MockMvc mockMvc;
    @Autowired private SurveyTemplateRepository surveyTemplateRepository;
    @Autowired private ApplicationSurveyRepository applicationSurveyRepository;
    @Autowired private AssessmentSurveyRequestRepository requestRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private com.faction.clientportal.service.ApiKeyService apiKeyService;
    @Autowired private com.faction.clientportal.audit.UserActivityLogRepository activityLog;

    private String adminToken;
    private String ownerToken;
    private String staffToken;
    private String unassignedStaffToken;
    private String noPermToken;
    private String appEditToken;
    private String readOwnedToken;
    private String otherOwnerToken;
    private String readerToken;
    private String externalNoScopeToken;
    private String ownerId;
    private String ownerReaderId;
    private String otherOwnerId;
    private Application app;
    private Application otherApp;
    private Assessment assessment;
    private SurveyTemplate template;
    private ApplicationSurvey survey;
    private AssessmentSurveyRequest request;

    @BeforeEach
    void setUp() {
        requestRepository.deleteAll();
        applicationSurveyRepository.deleteAll();
        assessmentRepository.deleteAll();
        applicationRepository.deleteAll();
        surveyTemplateRepository.deleteAll();
        userRepository.deleteAll();

        User admin = saveUser("admin", true);
        User owner = saveUser("owner", false);
        User staff = saveUser("staff", true);
        User unassigned = saveUser("unassigned", true);
        adminToken = token(admin, "super_admin");
        ownerToken = token(owner, "survey:complete", "applications:read:owned");
        ownerId = owner.getId();
        staffToken = token(staff, "assessments:edit:self", "assessments:read:self");
        unassignedStaffToken = token(unassigned, "assessments:edit:self", "assessments:read:self", "applications:read:all");
        noPermToken = token(admin, "assessments:read:team");
        User editor = saveUser("editor", true);
        appEditToken = token(editor, "applications:edit:all");
        User ownerReader = saveUser("ownerreader", false);
        readOwnedToken = token(ownerReader, "applications:read:owned");
        User otherOwner = saveUser("otherowner", false);
        otherOwnerToken = token(otherOwner, "survey:complete", "applications:read:owned");
        ownerReaderId = ownerReader.getId();
        otherOwnerId = otherOwner.getId();
        User reader = saveUser("reader", true);
        readerToken = token(reader, "applications:read:all");
        User externalNoScope = saveUser("externalnoscope", false);
        externalNoScopeToken = token(externalNoScope, "survey:complete");

        app = saveApp("App One");
        otherApp = saveApp("App Two");
        assessment = saveAssessment("Assessment One", app.getId(), List.of(staff.getId()));
        template = saveTemplate("Security Survey");
        survey = saveSurvey(app, template);
        request = requestRepository.save(AssessmentSurveyRequest.builder()
                .assessmentId(assessment.getId()).applicationSurveyId(survey.getId())
                .requestedBy("admin").requestedAt(Instant.now()).build());
    }

    private ApplicationSurvey saveSurvey(Application application, SurveyTemplate t) {
        return applicationSurveyRepository.save(ApplicationSurvey.builder()
                .applicationId(application.getId()).templateId(t.getId()).templateName(t.getName())
                .status(SurveyStatus.INCOMPLETE)
                .responses(List.of(SurveyResponse.builder().questionId("q1").questionText("Do you use MFA?")
                        .fieldType(SurveyFieldType.YES_NO).order(0).build()))
                .createdBy("admin").lastUpdatedBy("admin")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build());
    }

    private String surveyUrl(Application a, ApplicationSurvey s) {
        return "/api/v1/applications/" + a.getId() + "/surveys/" + s.getId();
    }

    private static final String ANSWER_AND_COMPLETE =
            "{\"responses\":[{\"questionId\":\"q1\",\"answer\":\"Yes\",\"order\":0}],\"complete\":true}";

    @Test
    void listForApplication_returnsEverySurvey() throws Exception {
        saveSurvey(app, saveTemplate("Architecture Review"));

        mockMvc.perform(get("/api/v1/applications/" + app.getId() + "/surveys")
                        .header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].responses").doesNotExist())
                .andExpect(jsonPath("$.data[1].responses").doesNotExist());
    }

    @Test
    void getSurvey_includesResponses() throws Exception {
        mockMvc.perform(get(surveyUrl(app, survey)).header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(survey.getId()))
                .andExpect(jsonPath("$.data.responses", hasSize(1)));
    }

    @Test
    void internalWithoutApplicationRead_cannotListOrGetSurveys_403() throws Exception {
        mockMvc.perform(get("/api/v1/applications/" + app.getId() + "/surveys")
                        .header("Authorization", "Bearer " + noPermToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(surveyUrl(app, survey)).header("Authorization", "Bearer " + noPermToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void externalWithSurveyCompleteButNoOwnedOrOrgScope_cannotEdit_403() throws Exception {
        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + externalNoScopeToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isForbidden());
        assertThat(applicationSurveyRepository.findById(survey.getId()).orElseThrow().getStatus())
                .isEqualTo(SurveyStatus.INCOMPLETE);
    }

    @Test
    void ownerCompletes_confirmsOpenRequest() throws Exception {
        assignOwner(app, ownerId);
        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.completedBy").value("owner"))
                .andExpect(jsonPath("$.data.responses[0].answer").value("Yes"));

        AssessmentSurveyRequest confirmed = requestRepository.findById(request.getId()).orElseThrow();
        assertThat(confirmed.getConfirmedBy()).isEqualTo("owner");
        assertThat(confirmed.getConfirmedAt()).isNotNull();
    }

    @Test
    void staffWithoutOpenRequest_canReadButNotEdit() throws Exception {
        mockMvc.perform(get(surveyUrl(app, survey)).header("Authorization", "Bearer " + unassignedStaffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(false));

        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + unassignedStaffToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffAssignedToRequestingAssessment_canEdit() throws Exception {
        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responses\":[{\"questionId\":\"q1\",\"answer\":\"No\",\"order\":0}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responses[0].answer").value("No"));
    }

    @Test
    void updateSurvey_withoutPermission_403() throws Exception {
        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + noPermToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteSurvey_withApplicationEdit_removesSurveyAndRequests() throws Exception {
        mockMvc.perform(delete(surveyUrl(app, survey)).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(applicationSurveyRepository.findById(survey.getId())).isEmpty();
        assertThat(requestRepository.findById(request.getId())).isEmpty();
    }

    @Test
    void deleteSurvey_staffWithApplicationEdit_204() throws Exception {
        mockMvc.perform(delete(surveyUrl(app, survey)).header("Authorization", "Bearer " + appEditToken))
                .andExpect(status().isNoContent());
        assertThat(applicationSurveyRepository.findById(survey.getId())).isEmpty();
    }

    @Test
    void deleteSurvey_withoutApplicationEditPermission_403() throws Exception {
        mockMvc.perform(delete(surveyUrl(app, survey)).header("Authorization", "Bearer " + noPermToken))
                .andExpect(status().isForbidden());
        assertThat(applicationSurveyRepository.findById(survey.getId())).isPresent();
    }

    @Test
    void deleteSurvey_externalOwnerOfApplication_403() throws Exception {
        assignOwner(app, ownerReaderId);
        mockMvc.perform(delete(surveyUrl(app, survey)).header("Authorization", "Bearer " + readOwnedToken))
                .andExpect(status().isForbidden());
        assertThat(applicationSurveyRepository.findById(survey.getId())).isPresent();
    }

    @Test
    void ownerCompleting_surveyOnApplicationTheyDoNotOwn_403() throws Exception {
        assignOwner(otherApp, otherOwnerId);
        mockMvc.perform(put(surveyUrl(app, survey)).header("Authorization", "Bearer " + otherOwnerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isForbidden());
        assertThat(applicationSurveyRepository.findById(survey.getId()).orElseThrow().getStatus())
                .isEqualTo(SurveyStatus.INCOMPLETE);
    }

    @Test
    void deleteApplication_removesItsSurveysAndRequests() throws Exception {
        ApplicationSurvey otherSurvey = saveSurvey(otherApp, template);

        mockMvc.perform(delete("/api/v1/applications/" + app.getId()).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        assertThat(applicationRepository.findById(app.getId())).isEmpty();
        assertThat(applicationSurveyRepository.findById(survey.getId())).isEmpty();
        assertThat(requestRepository.findById(request.getId())).isEmpty();
        assertThat(applicationSurveyRepository.findById(otherSurvey.getId())).isPresent();
    }

    // ---------- questionnaire import ----------

    private static final String IMPORT_URL = "/api/v1/application-surveys/import";

    private static String importBody(String appId, String... questionAnswerPairs) {
        StringBuilder answers = new StringBuilder();
        for (int i = 0; i + 1 < questionAnswerPairs.length; i += 2) {
            if (answers.length() > 0) answers.append(',');
            answers.append("{\"question\":\"").append(questionAnswerPairs[i])
                    .append("\",\"answer\":\"").append(questionAnswerPairs[i + 1]).append("\"}");
        }
        return "{\"templateName\":\"Scoping Questionnaire\",\"appId\":\"" + appId + "\",\"answers\":[" + answers + "]}";
    }

    private Application saveAppWithAppId(String name, String appId) {
        return applicationRepository.save(Application.builder()
                .name(name).appId(appId).description("test app")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    @Test
    void import_createsTemplateAndSurvey_thenRerunIsUnchanged() throws Exception {
        Application imported = saveAppWithAppId("Example App", "APP-001");
        String body = importBody("APP-001", "Application", "APP-001: Example App", "Tier", "2", "Owner", " -Not Set-");
        long templatesBefore = surveyTemplateRepository.count();

        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applicationId").value(imported.getId()))
                .andExpect(jsonPath("$.data.applicationName").value("Example App"))
                .andExpect(jsonPath("$.data.action").value("CREATED"))
                .andExpect(jsonPath("$.data.templateAction").value("CREATED"))
                .andExpect(jsonPath("$.data.surveyId").isNotEmpty())
                .andExpect(jsonPath("$.data.warnings", hasSize(0)));
        assertThat(surveyTemplateRepository.count()).isEqualTo(templatesBefore + 1);

        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("UPDATED"))
                .andExpect(jsonPath("$.data.templateAction").value("UNCHANGED"));
        assertThat(surveyTemplateRepository.count()).isEqualTo(templatesBefore + 1);

        List<ApplicationSurvey> saved = applicationSurveyRepository.findByApplicationIdOrderByCreatedAtAsc(imported.getId());
        assertThat(saved).hasSize(1);
        mockMvc.perform(get(surveyUrl(imported, saved.get(0))).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.completedBy").value("Imported"))
                .andExpect(jsonPath("$.data.completedAt").doesNotExist())
                .andExpect(jsonPath("$.data.changedCount").value(0))
                .andExpect(jsonPath("$.data.responses[*].questionText", contains("Application", "Tier", "Owner")))
                .andExpect(jsonPath("$.data.responses[1].answer").value("2"))
                .andExpect(jsonPath("$.data.responses[2].answer").doesNotExist());
        // No chat messages and no assessment requests come from an import.
        assertThat(requestRepository.findByApplicationSurveyId(saved.get(0).getId())).isEmpty();
        assertThat(applicationRepository.findById(imported.getId()).orElseThrow().getComments()).isNullOrEmpty();
    }

    @Test
    void import_dryRun_savesNothing() throws Exception {
        saveAppWithAppId("Example App", "APP-001");
        long templatesBefore = surveyTemplateRepository.count();
        long surveysBefore = applicationSurveyRepository.count();

        mockMvc.perform(post(IMPORT_URL + "?dryRun=true").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("CREATED"))
                .andExpect(jsonPath("$.data.templateAction").value("CREATED"))
                .andExpect(jsonPath("$.data.surveyId").doesNotExist());

        assertThat(surveyTemplateRepository.count()).isEqualTo(templatesBefore);
        assertThat(applicationSurveyRepository.count()).isEqualTo(surveysBefore);
    }

    @Test
    void import_dryRunWritesNoActivityRow_realImportWritesOne() throws Exception {
        saveAppWithAppId("Example App", "APP-001");
        activityLog.deleteAll();

        mockMvc.perform(post(IMPORT_URL + "?dryRun=true").header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isOk());
        assertThat(activityLog.findAll()).isEmpty();

        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isOk());
        String surveyId = applicationSurveyRepository.findAll().stream()
                .filter(s -> "Scoping Questionnaire".equals(s.getTemplateName())).findFirst().orElseThrow().getId();
        assertThat(activityLog.findAll()).singleElement().satisfies(row ->
                assertThat(row.getRecordId()).isEqualTo(surveyId));
    }

    @Test
    void import_unknownOrSoftDeletedAppId_404() throws Exception {
        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("77777", "Tier", "2")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", containsString("77777")));

        Application deleted = saveAppWithAppId("Gone", "APP-001");
        deleted.setDeletedAt(LocalDateTime.now());
        applicationRepository.save(deleted);
        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", containsString("APP-001")));
        assertThat(applicationSurveyRepository.findByApplicationIdOrderByCreatedAtAsc(deleted.getId())).isEmpty();
    }

    @Test
    void import_blankTemplateName_400() throws Exception {
        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateName\":\" \",\"appId\":\"APP-001\",\"answers\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void import_staffWithoutTemplatePermission_403() throws Exception {
        saveAppWithAppId("Example App", "APP-001");
        long templatesBefore = surveyTemplateRepository.count();
        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + unassignedStaffToken)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isForbidden());
        assertThat(surveyTemplateRepository.count()).isEqualTo(templatesBefore);
    }

    @Test
    void import_withApiKey_holdingTemplatePermissions() throws Exception {
        saveAppWithAppId("Example App", "APP-001");
        String key = apiKeyService.createSystemKey("survey-import-" + java.util.UUID.randomUUID(),
                List.of("survey:create", "survey:edit")).secret();

        mockMvc.perform(post(IMPORT_URL).header("Authorization", "Bearer " + key)
                        .contentType(MediaType.APPLICATION_JSON).content(importBody("APP-001", "Tier", "2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("CREATED"));
    }

    private void assignOwner(Application target, String userId) {
        target.setAssignedUsers(List.of(AssignedUser.builder().userId(userId).displayName("o")
                .email("o@test.com").accessLevel("READ").build()));
        applicationRepository.save(target);
    }

    @Test
    void surveyOfAnotherApplication_404() throws Exception {
        mockMvc.perform(get(surveyUrl(otherApp, survey)).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(surveyUrl(otherApp, survey)).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(ANSWER_AND_COMPLETE))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(surveyUrl(otherApp, survey)).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    private User saveUser(String username, boolean internal) {
        return userRepository.save(User.builder()
                .username(username).email(username + "@test.com").password("n/a")
                .firstName(username).lastName("User").loginOption(LoginOption.NATIVE)
                .isInternal(internal).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }

    private String token(User user, String... authorities) {
        return jwtService.generateToken(user.getUsername(),
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }

    private SurveyTemplate saveTemplate(String name) {
        return surveyTemplateRepository.save(SurveyTemplate.builder()
                .name(name)
                .questions(List.of(SurveyTemplateQuestion.builder().id("q1").text("Do you use MFA?")
                        .fieldType(SurveyFieldType.YES_NO).order(0).build()))
                .active(true).createdBy("admin").lastUpdatedBy("admin")
                .createdAt(Instant.now()).updatedAt(Instant.now()).build());
    }

    private Application saveApp(String name) {
        return applicationRepository.save(Application.builder()
                .name(name).description("test app")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private Assessment saveAssessment(String name, String appId, List<String> assessorIds) {
        return assessmentRepository.save(Assessment.builder()
                .name(name).applicationId(appId).assessmentTypeId("type-1").status("Testing")
                .assessorIds(assessorIds).createdAt(LocalDateTime.now()).build());
    }
}
