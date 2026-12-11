package com.faction.clientportal.controller.v1;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.CreateAssessmentRequest;
import com.faction.clientportal.dto.UpdateAssessmentRequest;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.*;
import com.faction.clientportal.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AssessmentControllerTest extends TestContainersConfig {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AssessmentRepository assessmentRepository;

    @Autowired
    private com.faction.clientportal.repository.AssessmentSurveyRequestRepository assessmentSurveyRequestRepository;
    @Autowired
    private com.faction.clientportal.repository.ApplicationSurveyRepository applicationSurveyRepository;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private AssessmentTypeRepository assessmentTypeRepository;

    @Autowired
    private ReportTemplateRepository reportTemplateRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private Role superAdminRole;
    private User testUser;
    private String jwtToken;
    private Organization testOrganization;
    private Application testApplication;
    private AssessmentType testAssessmentType;
    private ReportTemplate testTemplate;

    @BeforeEach
    void setUp() {
        assessmentSurveyRequestRepository.deleteAll();
        applicationSurveyRepository.deleteAll();
        assessmentRepository.deleteAll();
        reportTemplateRepository.deleteAll();
        assessmentTypeRepository.deleteAll();
        applicationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();

        // Create SuperAdmin role
        superAdminRole = Role.builder()
                .name("SuperAdmin")
                .description("Super Administrator with full access")
                .permissions(List.of("super_admin"))
                .build();
        superAdminRole = roleRepository.save(superAdminRole);

        // Create test user
        testUser = User.builder()
                .username("testuser")
                .email("test@example.com")
                .password(passwordEncoder.encode("password"))
                .firstName("Test")
                .lastName("User")
                .loginOption(LoginOption.NATIVE)
                .roleIds(List.of(superAdminRole.getId()))
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        testUser = userRepository.save(testUser);

        // Generate JWT token
        jwtToken = jwtService.generateToken(
                testUser.getUsername(),
                List.of(new SimpleGrantedAuthority("super_admin"))
        );

        // Create test organization
        testOrganization = Organization.builder()
                .name("Test Organization")
                .description("Test Description")
                .build();
        testOrganization = organizationRepository.save(testOrganization);

        // Create test application
        testApplication = Application.builder()
                .name("Test Application")
                .description("Test App Description")
                .organizationId(testOrganization.getId())
                .createdAt(LocalDateTime.now())
                .build();
        testApplication = applicationRepository.save(testApplication);

        // Create test assessment type
        testAssessmentType = AssessmentType.builder()
                .name("Penetration Test")
                .description("Security assessment")
                .createdAt(LocalDateTime.now())
                .build();
        testAssessmentType = assessmentTypeRepository.save(testAssessmentType);

        // Create test report template
        testTemplate = ReportTemplate.builder()
                .name("Test Template")
                .description("Test template description")
                .assessmentTypeId(testAssessmentType.getId())
                .version(1)
                .active(true)
                .userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now())
                .build();
        testTemplate = reportTemplateRepository.save(testTemplate);
    }

    @Test
    void testCreateAssessment_Success() throws Exception {
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Test Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .startDate(LocalDateTime.now())
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .scope("Test scope content")
                .initialFieldValues(new HashMap<>())
                .build();

        mockMvc.perform(post("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("Test Assessment"))
                .andExpect(jsonPath("$.data.assessorIds", hasSize(1)))
                .andExpect(jsonPath("$.data.engagementManagerId").value(testUser.getId()))
                .andExpect(jsonPath("$.data.scope").value("Test scope content"));
    }

    @Test
    void testGetMetrics_Success() throws Exception {
        // Create assessments with different statuses
        createTestAssessment("Assessment 1", "New");
        createTestAssessment("Assessment 2", "Testing");
        createTestAssessment("Assessment 3", "Completed");
        createTestAssessment("Assessment 4", "Testing");

        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalCount").value(4))
                .andExpect(jsonPath("$.data.statusCounts.New").value(1))
                .andExpect(jsonPath("$.data.statusCounts.Testing").value(2))
                .andExpect(jsonPath("$.data.statusCounts.Completed").value(1))
                .andExpect(jsonPath("$.data.draftCount").doesNotExist());
    }

    @Test
    void testGetMetrics_WithOrganizationFilter() throws Exception {
        // Create assessments
        createTestAssessment("Assessment 1", "New");
        createTestAssessment("Assessment 2", "Testing");

        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("organizationId", testOrganization.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    @Test
    void testGetCalendarView_Success() throws Exception {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(30);

        // Create assessments with date ranges
        createTestAssessmentWithDates("Assessment 1", start.plusDays(5), start.plusDays(7));
        createTestAssessmentWithDates("Assessment 2", start.plusDays(10), start.plusDays(12));

        mockMvc.perform(get("/api/v1/assessments/calendar")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("startDate", start.toString())
                        .param("endDate", end.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data", hasSize(2)));
    }

    @Test
    void testCheckConflicts_Found() throws Exception {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        // Create existing assessment
        Assessment existing = createTestAssessmentWithDates("Existing Assessment", start.plusDays(3), start.plusDays(5));
        existing.setAssessorIds(List.of(testUser.getId()));
        assessmentRepository.save(existing);

        // Check for conflicts with overlapping dates and same assessor
        String requestBody = objectMapper.writeValueAsString(new HashMap<String, Object>() {{
            put("assessmentId", null);
            put("assessorIds", List.of(testUser.getId()));
            put("startDate", start.plusDays(2).toString());
            put("endDate", start.plusDays(4).toString());
        }});

        mockMvc.perform(post("/api/v1/assessments/check-conflicts")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Existing Assessment"));
    }

    @Test
    void testCheckConflicts_None() throws Exception {
        LocalDateTime start = LocalDateTime.now();

        String requestBody = objectMapper.writeValueAsString(new HashMap<String, Object>() {{
            put("assessmentId", null);
            put("assessorIds", List.of(testUser.getId()));
            put("startDate", start.plusDays(10).toString());
            put("endDate", start.plusDays(12).toString());
        }});

        mockMvc.perform(post("/api/v1/assessments/check-conflicts")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void testExportToCsv_Success() throws Exception {
        createTestAssessment("Assessment 1", "New");
        createTestAssessment("Assessment 2", "Testing");

        mockMvc.perform(get("/api/v1/assessments/export/csv")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                .andExpect(content().string(containsString("ID,Name,Status")))
                .andExpect(content().string(containsString("Assessment 1")))
                .andExpect(content().string(containsString("Assessment 2")));
    }

    @Test
    void testUpdateAssessment_WithEngagementFields() throws Exception {
        Assessment assessment = createTestAssessment("Original Assessment", "New");

        UpdateAssessmentRequest updateRequest = UpdateAssessmentRequest.builder()
                .name("Updated Assessment")
                .status("Testing")
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .remediationManagerId(testUser.getId())
                .scope("Updated scope")
                .build();

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("Updated Assessment"))
                .andExpect(jsonPath("$.data.status").value("Testing"))
                .andExpect(jsonPath("$.data.scope").value("Updated scope"))
                .andExpect(jsonPath("$.data.engagementManagerId").value(testUser.getId()));
    }

    @Test
    void testGetAssessment_Success() throws Exception {
        Assessment assessment = createTestAssessment("Test Assessment", "New");

        mockMvc.perform(get("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(assessment.getId()))
                .andExpect(jsonPath("$.data.name").value("Test Assessment"));
    }

    @Test
    void testDeleteAssessment_Success() throws Exception {
        Assessment assessment = createTestAssessment("Assessment to Delete", "New");

        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        // Verify soft delete
        Assessment deleted = assessmentRepository.findById(assessment.getId()).orElse(null);
        assert deleted != null;
        assert deleted.getDeletedAt() != null;
    }

    // ==================== assessments:edit:all PERMISSION TESTS ====================

    @Test
    void editAllUser_CanViewAllAssessments() throws Exception {
        User editAllUser = User.builder()
                .username("editalluser")
                .email("editall@example.com")
                .firstName("EditAll")
                .lastName("User")
                .password(passwordEncoder.encode("password"))
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        editAllUser = userRepository.save(editAllUser);

        createTestAssessment("Assessment Alpha", "New");
        createTestAssessment("Assessment Beta", "Testing");

        // assessments:edit:all also grants read:all access per the controller @PreAuthorize
        String token = jwtService.generateToken(
                editAllUser.getUsername(),
                List.of(
                        new SimpleGrantedAuthority("assessments:edit:all"),
                        new SimpleGrantedAuthority("assessments:read:all")
                )
        );

        // Can list all assessments
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    @Test
    void editAllUser_CanViewAssessmentById() throws Exception {
        User editAllUser = User.builder()
                .username("editallview")
                .email("editallview@example.com")
                .firstName("EditAllView")
                .lastName("User")
                .password(passwordEncoder.encode("password"))
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        editAllUser = userRepository.save(editAllUser);

        Assessment assessment = createTestAssessment("Viewable Assessment", "New");

        String token = jwtService.generateToken(
                editAllUser.getUsername(),
                List.of(
                        new SimpleGrantedAuthority("assessments:edit:all"),
                        new SimpleGrantedAuthority("assessments:read:all")
                )
        );

        mockMvc.perform(get("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("Viewable Assessment"));
    }

    @Test
    void editAllUser_CanUpdateAssessment() throws Exception {
        User editAllUser = User.builder()
                .username("editalledit")
                .email("editalledit@example.com")
                .firstName("EditAllEdit")
                .lastName("User")
                .password(passwordEncoder.encode("password"))
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        editAllUser = userRepository.save(editAllUser);

        Assessment assessment = createTestAssessment("Editable Assessment", "New");

        String token = jwtService.generateToken(
                editAllUser.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:edit:all"))
        );

        UpdateAssessmentRequest updateRequest = UpdateAssessmentRequest.builder()
                .name("Editable Assessment Updated")
                .status("Testing")
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .scope("Updated scope")
                .build();

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("Editable Assessment Updated"))
                .andExpect(jsonPath("$.data.status").value("Testing"));
    }

    @Test
    void editAllUser_CannotDeleteAssessment() throws Exception {
        User editAllUser = User.builder()
                .username("editallnodelete")
                .email("editallnodelete@example.com")
                .firstName("EditAllNoDelete")
                .lastName("User")
                .password(passwordEncoder.encode("password"))
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        editAllUser = userRepository.save(editAllUser);

        Assessment assessment = createTestAssessment("Protected Assessment", "New");

        String token = jwtService.generateToken(
                editAllUser.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:edit:all"))
        );

        // Delete requires assessments:delete:all or super_admin
        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void userWithoutAssessmentPermissions_CannotViewOrEditAssessments() throws Exception {
        User noAccessUser = User.builder()
                .username("noaccessassess")
                .email("noaccess@assess.com")
                .firstName("NoAccess")
                .lastName("User")
                .password(passwordEncoder.encode("password"))
                .loginOption(LoginOption.NATIVE)
                .isInternal(true)
                .createdAt(LocalDateTime.now())
                .build();
        noAccessUser = userRepository.save(noAccessUser);

        Assessment assessment = createTestAssessment("Restricted Assessment", "New");

        String token = jwtService.generateToken(
                noAccessUser.getUsername(),
                List.of(new SimpleGrantedAuthority("applications:read:owned"))
        );

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void testCreateAssessment_ScopeLongerThan255Chars() throws Exception {
        // scope was varchar(255) (no columnDefinition) — real rich-text scopes
        // are far longer and failed to save.
        String longScope = "<p>" + "scope ".repeat(200) + "</p>";
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Long Scope Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .assessorIds(List.of(testUser.getId()))
                .startDate(LocalDateTime.now())
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .scope(longScope)
                .initialFieldValues(new HashMap<>())
                .build();

        mockMvc.perform(post("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope").value(longScope));
    }

    @Test
    void testSearchAssessments_AssignedToMe_MatchesByUserId() throws Exception {
        // The JWT principal is the USERNAME; assignments store user IDs. The
        // controller must resolve username -> id or this filter matches nothing.
        Assessment mine = createTestAssessment("Assigned To Me", "Testing");
        mine.setAssessorIds(new ArrayList<>(List.of(testUser.getId())));
        assessmentRepository.save(mine);

        createTestAssessment("Someone Else's", "Testing");

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assignedToMe", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Assigned To Me"));
    }

    @Test
    void testSearchAssessments_AssignedToMe_MatchesEngagementManager() throws Exception {
        Assessment mine = createTestAssessment("Managed By Me", "Testing");
        mine.setEngagementManagerId(testUser.getId());
        assessmentRepository.save(mine);

        createTestAssessment("Unrelated", "Testing");

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assignedToMe", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Managed By Me"));
    }

    // ── Completion date ────────────────────────────────────────────────────────

    @Test
    void testUpdateAssessment_AcceptsAnExplicitCompletedDate() throws Exception {
        // Importers load historical work, so the record has to carry the date testing actually
        // finished rather than the moment the import ran.
        Assessment assessment = createTestAssessment("Historic Test", "Testing");

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Historic Test\",\"status\":\"Completed\","
                                + "\"completedDate\":\"2026-04-08T06:11:39\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Completed"))
                .andExpect(jsonPath("$.data.completedDate").value("2026-04-08T06:11:39"));

        // Re-finalizing an already-completed assessment (what a re-run does) corrects the date.
        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Historic Test\",\"status\":\"Completed\","
                                + "\"completedDate\":\"2026-05-01T10:00:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedDate").value("2026-05-01T10:00:00"));
    }

    @Test
    void testUpdateAssessment_StampsCompletionNowWhenNoDateGiven() throws Exception {
        Assessment assessment = createTestAssessment("Finished Today", "Testing");

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Finished Today\",\"status\":\"Completed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completedDate").exists());

        org.assertj.core.api.Assertions
                .assertThat(assessmentRepository.findById(assessment.getId()).orElseThrow().getCompletedDate())
                .isAfter(LocalDateTime.now().minusMinutes(5));
    }

    // ── Status and open-survey filters ─────────────────────────────────────────

    @Test
    void testSearchAssessments_FilteredByCompletedDateRange() throws Exception {
        Assessment recent = createTestAssessment("Recent", "Completed");
        recent.setCompletedDate(LocalDateTime.now().minusDays(2));
        assessmentRepository.save(recent);
        Assessment old = createTestAssessment("Old", "Completed");
        old.setCompletedDate(LocalDateTime.now().minusDays(60));
        assessmentRepository.save(old);

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("showCompleted", "true")
                        .param("completedDateFrom", LocalDateTime.now().minusDays(7).toString())
                        .param("completedDateTo", LocalDateTime.now().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Recent"));
    }

    @Test
    void testUpdateAssessment_TypeChangeWithoutTemplate_adoptsTheNewTypesTemplate() throws Exception {
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        ReportTemplate mobileTemplate = reportTemplateRepository.save(ReportTemplate.builder()
                .name("Mobile Template")
                .description("Template for the mobile type")
                .assessmentTypeId(mobile.getId())
                .version(1)
                .active(true)
                .userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now())
                .build());

        Assessment assessment = createTestAssessment("Switches type", "New");
        assessment.setFieldValues(new HashMap<>(Map.of("oldField", "snapshotted from the old type")));
        assessmentRepository.save(assessment);

        // The Edit info dialog changes the type without naming a template. The assessment adopts the
        // new type's own template, exactly as creation resolves one, instead of being rejected for
        // still pointing at the old type's template.
        UpdateAssessmentRequest updateRequest = UpdateAssessmentRequest.builder()
                .assessmentTypeId(mobile.getId())
                .build();

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assessmentTypeId").value(mobile.getId()))
                .andExpect(jsonPath("$.data.reportTemplateId").value(mobileTemplate.getId()))
                // Field values were snapshotted from the old type's template, so they do not carry over.
                .andExpect(jsonPath("$.data.fieldValues").isEmpty());
    }

    @Test
    void testUpdateAssessment_TypeChangeWithBlankTemplate_alsoAdoptsTheNewTypesTemplate() throws Exception {
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        ReportTemplate mobileTemplate = reportTemplateRepository.save(ReportTemplate.builder()
                .name("Mobile Template")
                .assessmentTypeId(mobile.getId())
                .version(1)
                .active(true)
                .userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now())
                .build());
        Assessment assessment = createTestAssessment("Blank template", "New");

        // The full edit form clears its template picker on a type change and still sends the empty
        // field, so blank has to mean "named none" rather than a template id that cannot be found.
        UpdateAssessmentRequest updateRequest = UpdateAssessmentRequest.builder()
                .assessmentTypeId(mobile.getId())
                .reportTemplateId("")
                .build();

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assessmentTypeId").value(mobile.getId()))
                .andExpect(jsonPath("$.data.reportTemplateId").value(mobileTemplate.getId()));
    }

    @Test
    void testUpdateAssessment_TypeChangeWithMismatchedTemplate_isStillRejected() throws Exception {
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        Assessment assessment = createTestAssessment("Keeps its guard", "New");

        // Naming a template that belongs to a different type is a caller error, not something to
        // resolve away: only an unnamed template is filled in for the caller.
        UpdateAssessmentRequest updateRequest = UpdateAssessmentRequest.builder()
                .assessmentTypeId(mobile.getId())
                .reportTemplateId(testTemplate.getId())
                .build();

        mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testGetMetrics_FilteredBySeveralTypes() throws Exception {
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        AssessmentType cloud = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Cloud").createdAt(LocalDateTime.now()).build());
        createTestAssessment("Web one", "New");
        Assessment m = createTestAssessment("Mobile one", "Testing");
        m.setAssessmentTypeId(mobile.getId());
        assessmentRepository.save(m);
        Assessment c = createTestAssessment("Cloud one", "Completed");
        c.setAssessmentTypeId(cloud.getId());
        assessmentRepository.save(c);

        // The Scheduling pills count only the selected types, so each pill agrees with the calendar
        // and list beneath it instead of counting every assessment on the install.
        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assessmentTypeIds", mobile.getId(), cloud.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.statusCounts.Testing").value(1))
                .andExpect(jsonPath("$.data.statusCounts.Completed").value(1))
                // The unselected type's assessment is gone, not merely outnumbered.
                .andExpect(jsonPath("$.data.statusCounts.New").doesNotExist());

        // Comma-joined works too — that is how the UI sends a multi-select.
        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assessmentTypeIds", mobile.getId() + "," + cloud.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(2));

        // No types selected: every assessment still counts, as before.
        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(3));
    }

    @Test
    void testSearchAssessments_FilteredBySeveralTypes() throws Exception {
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        AssessmentType cloud = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Cloud").createdAt(LocalDateTime.now()).build());
        createTestAssessment("Web one", "Testing");
        Assessment m = createTestAssessment("Mobile one", "Testing");
        m.setAssessmentTypeId(mobile.getId());
        assessmentRepository.save(m);
        Assessment c = createTestAssessment("Cloud one", "Testing");
        c.setAssessmentTypeId(cloud.getId());
        assessmentRepository.save(c);

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assessmentTypeIds", mobile.getId(), cloud.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].name", containsInAnyOrder("Mobile one", "Cloud one")));

        // Comma-joined works too — that is how the UI sends a multi-select.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assessmentTypeIds", mobile.getId() + "," + cloud.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));
    }

    @Test
    void testSearchAssessments_FilteredBySeveralStatuses() throws Exception {
        createTestAssessment("Drafted", "New");
        createTestAssessment("Running", "Testing");
        createTestAssessment("Writing Up", "Reporting");

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("statuses", "Testing", "reporting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].name", containsInAnyOrder("Running", "Writing Up")));

        // A status nothing is in returns nothing rather than falling through to everything.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("statuses", "Planning"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void openSurveysFilter_onlyAssessmentsWithUnconfirmedRequests() throws Exception {
        Assessment withOpen = createTestAssessment("Has Open Survey", "Testing");
        Assessment allDone = createTestAssessment("Surveys Finished", "Testing");
        createTestAssessment("No Surveys", "Testing");

        ApplicationSurvey scoping = surveyFor("Scoping");
        ApplicationSurvey kickoff = surveyFor("Kickoff");
        request(withOpen, scoping, false);
        // A second, confirmed request on the same assessment must not cancel the open one out.
        request(withOpen, kickoff, true);
        request(allDone, scoping, true);

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("openSurveys", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Has Open Survey"));

        // Off (or absent) leaves the list alone.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("openSurveys", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)));
    }

    @Test
    void testSearchAssessments_OpenSurveysWithNoMatchesReturnsNothing() throws Exception {
        createTestAssessment("No Surveys At All", "Testing");

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("openSurveys", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)))
                .andExpect(jsonPath("$.pagination.totalElements").value(0));
    }

    @Test
    void testSearchAssessments_StatusAndOpenSurveyFiltersCombine() throws Exception {
        Assessment running = createTestAssessment("Running With Survey", "Testing");
        Assessment drafted = createTestAssessment("Draft With Survey", "New");
        ApplicationSurvey scoping = surveyFor("Scoping");
        request(running, scoping, false);
        request(drafted, scoping, false);

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("statuses", "Testing")
                        .param("openSurveys", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Running With Survey"));
    }

    // ── Survey status on the Scheduling page ─────────────────────────────────────

    @Test
    void searchAssessments_carriesSurveyStatusAndCounts() throws Exception {
        Assessment none = createTestAssessment("Survey None", "Testing");
        Assessment waiting = createTestAssessment("Survey Waiting", "Testing");
        Assessment confirmed = createTestAssessment("Survey Confirmed", "Testing");
        Assessment mixed = createTestAssessment("Survey Mixed", "Testing");
        Assessment orphan = createTestAssessment("Survey Orphan", "Testing");

        ApplicationSurvey scoping = surveyFor("Scoping");
        ApplicationSurvey kickoff = surveyFor("Kickoff");
        request(waiting, scoping, false);
        request(confirmed, scoping, true);
        request(mixed, scoping, true);
        request(mixed, kickoff, false);
        // A request whose survey has since been deleted is ignored.
        assessmentSurveyRequestRepository.save(AssessmentSurveyRequest.builder()
                .assessmentId(orphan.getId()).applicationSurveyId("gone-survey").build());

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(5)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey None')].surveyStatus").value(org.hamcrest.Matchers.contains((Object) null)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey None')].surveyRequestCount").value(org.hamcrest.Matchers.contains(0)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Waiting')].surveyStatus").value(org.hamcrest.Matchers.contains("WAITING")))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Waiting')].surveyRequestCount").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Waiting')].surveyWaitingCount").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Confirmed')].surveyStatus").value(org.hamcrest.Matchers.contains("CONFIRMED")))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Confirmed')].surveyRequestCount").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Confirmed')].surveyWaitingCount").value(org.hamcrest.Matchers.contains(0)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Mixed')].surveyStatus").value(org.hamcrest.Matchers.contains("WAITING")))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Mixed')].surveyRequestCount").value(org.hamcrest.Matchers.contains(2)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Mixed')].surveyWaitingCount").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Orphan')].surveyStatus").value(org.hamcrest.Matchers.contains((Object) null)))
                .andExpect(jsonPath("$.data[?(@.name=='Survey Orphan')].surveyRequestCount").value(org.hamcrest.Matchers.contains(0)));
    }

    @Test
    void searchAssessments_surveyStatusFilter() throws Exception {
        Assessment waiting = createTestAssessment("Filter Waiting", "Testing");
        Assessment confirmed = createTestAssessment("Filter Confirmed", "Testing");
        Assessment mixed = createTestAssessment("Filter Mixed", "Testing");
        createTestAssessment("Filter None", "Testing");
        Assessment finished = createTestAssessment("Filter Finished", "Completed");
        ApplicationSurvey scoping = surveyFor("Scoping");
        ApplicationSurvey kickoff = surveyFor("Kickoff");
        request(finished, scoping, false);
        request(waiting, scoping, false);
        request(confirmed, scoping, true);
        request(mixed, scoping, true);
        request(mixed, kickoff, false);

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("surveyStatus", "waiting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].name", org.hamcrest.Matchers.containsInAnyOrder("Filter Waiting", "Filter Mixed")));

        // A completed assessment is never "waiting", even when completed ones are shown.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("showCompleted", "true")
                        .param("surveyStatus", "waiting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name", org.hamcrest.Matchers.containsInAnyOrder("Filter Waiting", "Filter Mixed")));

        // It still carries its own badge in the list.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("showCompleted", "true")
                        .param("search", "Filter Finished"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name=='Filter Finished')].surveyStatus").value(org.hamcrest.Matchers.contains("WAITING")));

        // Case-insensitive.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("surveyStatus", "CONFIRMED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].name").value("Filter Confirmed"));

        // openSurveys and surveyStatus intersect: waiting ∩ confirmed is nothing.
        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("openSurveys", "true")
                        .param("surveyStatus", "confirmed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)))
                .andExpect(jsonPath("$.pagination.totalElements").value(0));

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("openSurveys", "true")
                        .param("surveyStatus", "waiting"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));

        mockMvc.perform(get("/api/v1/assessments")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("surveyStatus", "bogus"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void metrics_countSurveyWaitingAndConfirmed() throws Exception {
        Assessment waiting = createTestAssessment("Metric Waiting", "Testing");
        Assessment confirmed = createTestAssessment("Metric Confirmed", "Testing");
        Assessment mixed = createTestAssessment("Metric Mixed", "Testing");
        Assessment deleted = createTestAssessment("Metric Deleted", "Testing");
        createTestAssessment("Metric None", "Testing");
        Assessment finishedWaiting = createTestAssessment("Metric Finished Waiting", "Completed");
        Assessment finishedConfirmed = createTestAssessment("Metric Finished Confirmed", "Completed");
        ApplicationSurvey scoping = surveyFor("Scoping");
        ApplicationSurvey kickoff = surveyFor("Kickoff");
        request(waiting, scoping, false);
        request(confirmed, scoping, true);
        request(mixed, scoping, true);
        request(mixed, kickoff, false);
        request(deleted, scoping, false);
        request(finishedWaiting, scoping, false);
        request(finishedConfirmed, scoping, true);
        deleted.setDeletedAt(LocalDateTime.now());
        assessmentRepository.save(deleted);

        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                // Completed assessments never count as waiting; a confirmed one still counts.
                .andExpect(jsonPath("$.data.surveyWaitingCount").value(2))
                .andExpect(jsonPath("$.data.surveyConfirmedCount").value(2));

        // The type filter narrows the survey counts like every other pill.
        AssessmentType mobile = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Mobile").createdAt(LocalDateTime.now()).build());
        confirmed.setAssessmentTypeId(mobile.getId());
        assessmentRepository.save(confirmed);
        mockMvc.perform(get("/api/v1/assessments/metrics")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("assessmentTypeIds", mobile.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.surveyWaitingCount").value(0))
                .andExpect(jsonPath("$.data.surveyConfirmedCount").value(1));
    }

    @Test
    void calendar_carriesSurveyStatus() throws Exception {
        LocalDateTime start = LocalDateTime.now();
        Assessment waiting = createTestAssessmentWithDates("Cal Waiting", start.plusDays(1), start.plusDays(3));
        createTestAssessmentWithDates("Cal None", start.plusDays(4), start.plusDays(6));
        request(waiting, surveyFor("Scoping"), false);

        mockMvc.perform(get("/api/v1/assessments/calendar")
                        .header("Authorization", "Bearer " + jwtToken)
                        .param("startDate", start.toString())
                        .param("endDate", start.plusDays(30).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name=='Cal Waiting')].surveyStatus").value(org.hamcrest.Matchers.contains("WAITING")))
                .andExpect(jsonPath("$.data[?(@.name=='Cal Waiting')].surveyWaitingCount").value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath("$.data[?(@.name=='Cal None')].surveyStatus").value(org.hamcrest.Matchers.contains((Object) null)));
    }

    // Helper methods
    private ApplicationSurvey surveyFor(String templateName) {
        return applicationSurveyRepository.findByApplicationIdAndTemplateId(testApplication.getId(), templateName)
                .orElseGet(() -> applicationSurveyRepository.save(ApplicationSurvey.builder()
                        .applicationId(testApplication.getId()).templateId(templateName).templateName(templateName)
                        .status(SurveyStatus.INCOMPLETE).build()));
    }

    private void request(Assessment assessment, ApplicationSurvey survey, boolean confirmed) {
        assessmentSurveyRequestRepository.save(AssessmentSurveyRequest.builder()
                .assessmentId(assessment.getId()).applicationSurveyId(survey.getId())
                .confirmedAt(confirmed ? java.time.Instant.now() : null).build());
    }

    // ── Assessor availability ────────────────────────────────────────────────────

    /** A booked assessment across the given window, assigned to the given assessors. */
    private Assessment booking(String name, LocalDateTime start, LocalDateTime end, List<String> assessorIds) {
        return assessmentRepository.save(Assessment.builder()
                .name(name)
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .reportTemplateVersion(testTemplate.getVersion())
                .templateName(testTemplate.getName())
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .status("Testing")
                .assessorIds(assessorIds)
                .startDate(start)
                .plannedEndDate(end)
                .createdBy(testUser.getUsername())
                .createdAt(LocalDateTime.now())
                .build());
    }

    private String availabilityRequest(String assessmentId, List<String> assessorIds,
                                       LocalDateTime start, LocalDateTime end) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("assessmentId", assessmentId);
        body.put("assessorIds", assessorIds);
        body.put("startDate", start.toString());
        body.put("endDate", end.toString());
        return objectMapper.writeValueAsString(body);
    }

    @Test
    void assessorAvailability_marksTheBookedOneBusyAndStillReportsTheFreeOne() throws Exception {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusDays(7);

        // Overlaps the middle of the proposed window.
        booking("Acme Q3", start.plusDays(2), start.plusDays(4), List.of("busy-user"));

        mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(availabilityRequest(null, List.of("busy-user", "free-user"), start, end)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].userId").value("busy-user"))
                .andExpect(jsonPath("$.data[0].busy").value(true))
                .andExpect(jsonPath("$.data[0].conflicts[0].name").value("Acme Q3"))
                // The free candidate is the point of the endpoint: an answer that lists only
                // busy people cannot annotate a picker.
                .andExpect(jsonPath("$.data[1].userId").value("free-user"))
                .andExpect(jsonPath("$.data[1].busy").value(false))
                .andExpect(jsonPath("$.data[1].conflicts.length()").value(0));
    }

    @Test
    void assessorAvailability_ignoresAnAssessmentOutsideTheWindow() throws Exception {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusDays(7);

        booking("Long finished", start.minusDays(30), start.minusDays(20), List.of("busy-user"));

        mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(availabilityRequest(null, List.of("busy-user"), start, end)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].busy").value(false));
    }

    @Test
    void assessorAvailability_doesNotCountTheAssessmentBeingEdited() throws Exception {
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusDays(7);

        Assessment editing = booking("Being rescheduled", start, end, List.of("busy-user"));

        mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                        .header("Authorization", "Bearer " + jwtToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(availabilityRequest(editing.getId(), List.of("busy-user"), start, end)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].busy").value(false));
    }

    @Test
    void assessorAvailability_isReachableByATeamScopedScheduler() throws Exception {
        // Whoever can reach the create screen must be able to ask this. check-conflicts is
        // gated on assessments:create:all alone, so a team-scoped scheduler gets a 403 there
        // and the conflict banner silently never appears for them.
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusDays(7);

        String teamToken = jwtService.generateToken(
                testUser.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:create:team"))
        );

        mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                        .header("Authorization", "Bearer " + teamToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(availabilityRequest(null, List.of("free-user"), start, end)))
                .andExpect(status().isOk());
    }

    @Test
    void assessorAvailability_isReachableByARetestScheduler() throws Exception {
        // The Schedule Retest page is open to anyone with vulnerabilities:create:* (a
        // Remediation or Pentester role) and asks this for its assessor warnings; without
        // assessments:create:* they must still get an answer, not a swallowed 403.
        LocalDateTime start = LocalDateTime.now().plusDays(1);
        LocalDateTime end = start.plusDays(7);
        booking("Acme Q3", start.plusDays(2), start.plusDays(4), List.of("busy-user"));

        for (String permission : List.of("vulnerabilities:create:team", "vulnerabilities:create:all",
                "vulnerabilities:create:assessment")) {
            String retestToken = jwtService.generateToken(
                    testUser.getUsername(), List.of(new SimpleGrantedAuthority(permission)));
            mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                            .header("Authorization", "Bearer " + retestToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(availabilityRequest(null, List.of("busy-user"), start, end)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].busy").value(true));
        }

        // Someone who can neither create assessments nor schedule retests still can't.
        String readOnlyToken = jwtService.generateToken(
                testUser.getUsername(), List.of(new SimpleGrantedAuthority("vulnerabilities:read:all")));
        mockMvc.perform(post("/api/v1/assessments/assessor-availability")
                        .header("Authorization", "Bearer " + readOnlyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(availabilityRequest(null, List.of("busy-user"), start, end)))
                .andExpect(status().isForbidden());
    }

    private Assessment createTestAssessment(String name, String status) {
        Assessment assessment = Assessment.builder()
                .name(name)
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .reportTemplateVersion(testTemplate.getVersion())
                .templateName(testTemplate.getName())
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .status(status)
                .assessorIds(new ArrayList<>())
                .createdBy(testUser.getUsername())
                .createdAt(LocalDateTime.now())
                .build();
        return assessmentRepository.save(assessment);
    }

    private Assessment createTestAssessmentWithDates(String name, LocalDateTime startDate, LocalDateTime endDate) {
        Assessment assessment = Assessment.builder()
                .name(name)
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .reportTemplateVersion(testTemplate.getVersion())
                .templateName(testTemplate.getName())
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .status("Testing")
                .assessorIds(new ArrayList<>())
                .startDate(startDate)
                .plannedEndDate(endDate)
                .createdBy(testUser.getUsername())
                .createdAt(LocalDateTime.now())
                .build();
        return assessmentRepository.save(assessment);
    }

    // ── CSV import ─────────────────────────────────────────────────────────

    private org.springframework.mock.web.MockMultipartFile importCsv(String body) {
        return new org.springframework.mock.web.MockMultipartFile("file", "assessments.csv", "text/csv",
                body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void importTemplate_IsDownloadable() throws Exception {
        mockMvc.perform(get("/api/v1/assessments/import/template")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=assessment-import-template.csv"))
                .andExpect(content().string(startsWith("name,appId,applicationName,assessmentType")));
    }

    @Test
    void importPreview_ReturnsRowsWithoutWriting() throws Exception {
        mockMvc.perform(multipart("/api/v1/assessments/import/preview")
                        .file(importCsv("""
                                name,applicationName,assessmentType,startDate,durationDays
                                CSV One,test application,penetration test,2026-10-05,5
                                """))
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.rows[0].application").value("Test Application"))
                .andExpect(jsonPath("$.data.rows[0].endDate").value("2026-10-10"));

        org.assertj.core.api.Assertions.assertThat(assessmentRepository.count()).isZero();
    }

    @Test
    void import_CreatesAssessments() throws Exception {
        mockMvc.perform(multipart("/api/v1/assessments/import")
                        .file(importCsv("""
                                name,applicationName,assessmentType,startDate,durationDays
                                CSV One,Test Application,Penetration Test,2026-10-05,5
                                CSV Two,Test Application,Penetration Test,2026-11-05,5
                                """))
                        .param("notifyStakeholders", "false")
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.created").value(2));

        org.assertj.core.api.Assertions.assertThat(assessmentRepository.count()).isEqualTo(2);
    }

    @Test
    void import_WithRowErrors_Returns400WithThePreview() throws Exception {
        mockMvc.perform(multipart("/api/v1/assessments/import")
                        .file(importCsv("""
                                name,applicationName,assessmentType,startDate,durationDays
                                CSV One,Test Application,No Such Type,2026-10-05,5
                                """))
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.rows[0].errors[0]").value("Unknown assessment type 'No Such Type'"));

        org.assertj.core.api.Assertions.assertThat(assessmentRepository.count()).isZero();
    }

    @Test
    void import_UnknownColumn_Returns400() throws Exception {
        mockMvc.perform(multipart("/api/v1/assessments/import/preview")
                        .file(importCsv("name,widgets\nx,3\n"))
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void import_RequiresCreateAll() throws Exception {
        // create:team is not enough: team scope isn't enforced on create, and a bulk tool
        // must not widen that gap.
        Role teamRole = roleRepository.save(Role.builder().name("TeamScheduler")
                .description("Team-scoped create")
                .permissions(List.of("assessments:create:team", "assessments:read:team")).build());
        User scheduler = userRepository.save(User.builder()
                .username("teamscheduler").email("teamscheduler@test.com")
                .firstName("Team").lastName("Scheduler")
                .password(passwordEncoder.encode("password")).loginOption(LoginOption.NATIVE)
                .roleIds(List.of(teamRole.getId())).teamIds(new ArrayList<>())
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        String token = jwtService.generateToken(scheduler.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:create:team"),
                        new SimpleGrantedAuthority("assessments:read:team")));

        mockMvc.perform(get("/api/v1/assessments/import/template")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/assessments/import/preview")
                        .file(importCsv("name\nx\n"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart("/api/v1/assessments/import")
                        .file(importCsv("name\nx\n"))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void importPreview_NewCampaignNeedsCampaignCreatePermission() throws Exception {
        Role schedulerRole = roleRepository.save(Role.builder().name("Scheduler")
                .description("Creates assessments, not campaigns")
                .permissions(List.of("assessments:create:all", "assessments:read:all")).build());
        User scheduler = userRepository.save(User.builder()
                .username("scheduler").email("scheduler@test.com")
                .firstName("Sche").lastName("Duler")
                .password(passwordEncoder.encode("password")).loginOption(LoginOption.NATIVE)
                .roleIds(List.of(schedulerRole.getId())).teamIds(new ArrayList<>())
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        String token = jwtService.generateToken(scheduler.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:create:all"),
                        new SimpleGrantedAuthority("assessments:read:all")));
        String body = """
                name,applicationName,assessmentType,startDate,durationDays,campaign
                CSV One,Test Application,Penetration Test,2026-10-05,5,Controller Campaign
                """;

        mockMvc.perform(multipart("/api/v1/assessments/import/preview")
                        .file(importCsv(body))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.rows[0].errors[0]").value(
                        "Campaign 'Controller Campaign' doesn't exist, and you don't have permission to create campaigns"));

        // The super admin in setUp may create it.
        mockMvc.perform(multipart("/api/v1/assessments/import/preview")
                        .file(importCsv(body))
                        .header("Authorization", "Bearer " + jwtToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.newCampaignCount").value(1));
    }
}
