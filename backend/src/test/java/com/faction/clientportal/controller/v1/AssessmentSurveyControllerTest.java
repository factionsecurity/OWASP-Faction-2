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
class AssessmentSurveyControllerTest extends TestContainersConfig {

    @Autowired private MockMvc mockMvc;
    @Autowired private SurveyTemplateRepository surveyTemplateRepository;
    @Autowired private ApplicationSurveyRepository applicationSurveyRepository;
    @Autowired private AssessmentSurveyRequestRepository requestRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;

    private String adminToken;
    private String noPermToken;
    private String readToken;
    private String unassignedStaffToken;
    private Application app;
    private Assessment assessment;
    private Assessment otherAssessment;
    private SurveyTemplate template;

    @BeforeEach
    void setUp() {
        requestRepository.deleteAll();
        applicationSurveyRepository.deleteAll();
        assessmentRepository.deleteAll();
        applicationRepository.deleteAll();
        surveyTemplateRepository.deleteAll();
        userRepository.deleteAll();

        User user = saveUser("admin", true);
        adminToken = token(user, "super_admin");
        noPermToken = token(user, "assessments:read:team");
        readToken = token(user, "assessments:read:all");
        unassignedStaffToken = token(saveUser("unassigned", true), "assessments:edit:self");

        app = saveApp("App One");
        assessment = saveAssessment("Assessment One", app.getId(), List.of());
        otherAssessment = saveAssessment("Assessment Two", app.getId(), List.of());
        template = saveTemplate("Security Survey");
    }

    private String addBody() {
        return "{\"templateId\":\"" + template.getId() + "\"}";
    }

    private String add(Assessment a) throws Exception {
        return mockMvc.perform(post("/api/v1/assessments/" + a.getId() + "/surveys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(addBody()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void addSurvey_createsApplicationSurveyAndRequest() throws Exception {
        mockMvc.perform(post("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(addBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.applicationSurveyId").isNotEmpty())
                .andExpect(jsonPath("$.data.assessmentId").value(assessment.getId()))
                .andExpect(jsonPath("$.data.templateName").value("Security Survey"))
                .andExpect(jsonPath("$.data.templateId").value(template.getId()))
                .andExpect(jsonPath("$.data.surveyStatus").value("INCOMPLETE"));

        assertThat(applicationSurveyRepository.findByApplicationIdOrderByCreatedAtAsc(app.getId())).hasSize(1);
        assertThat(requestRepository.findByAssessmentId(assessment.getId())).hasSize(1);
    }

    @Test
    void addSurvey_secondAssessmentSameTemplate_reusesSurvey() throws Exception {
        String first = add(assessment);
        String second = add(otherAssessment);

        String firstId = com.jayway.jsonpath.JsonPath.read(first, "$.data.applicationSurveyId");
        String secondId = com.jayway.jsonpath.JsonPath.read(second, "$.data.applicationSurveyId");
        assertThat(secondId).isEqualTo(firstId);
        assertThat(applicationSurveyRepository.count()).isEqualTo(1);
        assertThat(requestRepository.count()).isEqualTo(2);
    }

    @Test
    void addSurvey_withoutPermission_403() throws Exception {
        mockMvc.perform(post("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + noPermToken)
                        .contentType(MediaType.APPLICATION_JSON).content(addBody()))
                .andExpect(status().isForbidden());
    }

    @Test
    void addSurvey_staffNotAssignedToAssessment_403() throws Exception {
        mockMvc.perform(post("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + unassignedStaffToken)
                        .contentType(MediaType.APPLICATION_JSON).content(addBody()))
                .andExpect(status().isForbidden());
        assertThat(requestRepository.count()).isZero();
    }

    @Test
    void removeSurvey_staffNotAssignedToAssessment_403() throws Exception {
        add(assessment);
        AssessmentSurveyRequest request = requestRepository.findByAssessmentId(assessment.getId()).get(0);

        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId() + "/surveys/" + request.getId())
                        .header("Authorization", "Bearer " + unassignedStaffToken))
                .andExpect(status().isForbidden());
        assertThat(requestRepository.findById(request.getId())).isPresent();
    }

    @Test
    void addSurvey_templateNotFound_404() throws Exception {
        mockMvc.perform(post("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"templateId\":\"nope\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void getByAssessment_listsRequestsWithConfirmation() throws Exception {
        add(assessment);
        AssessmentSurveyRequest request = requestRepository.findByAssessmentId(assessment.getId()).get(0);
        request.setConfirmedBy("admin");
        request.setConfirmedAt(Instant.now());
        requestRepository.save(request);

        mockMvc.perform(get("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(request.getId()))
                .andExpect(jsonPath("$.data[0].confirmedBy").value("admin"))
                .andExpect(jsonPath("$.data[0].confirmedAt").isNotEmpty());
    }

    @Test
    void getByAssessment_emptyAssessment_returnsEmptyList() throws Exception {
        mockMvc.perform(get("/api/v1/assessments/" + assessment.getId() + "/surveys")
                        .header("Authorization", "Bearer " + readToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void removeSurvey_deletesRequestOnly_204() throws Exception {
        add(assessment);
        AssessmentSurveyRequest request = requestRepository.findByAssessmentId(assessment.getId()).get(0);

        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId() + "/surveys/" + request.getId())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(requestRepository.findById(request.getId())).isEmpty();
        assertThat(applicationSurveyRepository.count()).isEqualTo(1);
    }

    @Test
    void removeSurvey_withoutPermission_403() throws Exception {
        add(assessment);
        AssessmentSurveyRequest request = requestRepository.findByAssessmentId(assessment.getId()).get(0);

        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId() + "/surveys/" + request.getId())
                        .header("Authorization", "Bearer " + noPermToken))
                .andExpect(status().isForbidden());
        assertThat(requestRepository.findById(request.getId())).isPresent();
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
