package com.faction.clientportal.service;

import com.faction.clientportal.dto.*;
import com.faction.clientportal.model.*;
import com.faction.clientportal.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.repository.AssessmentSearchCriteria;
import com.faction.clientportal.repository.CompletedStatusFilter;
import com.faction.clientportal.testsupport.TestWorkflows;

@ExtendWith(MockitoExtension.class)
class AssessmentServiceTest {

    @Mock
    private AssessmentRepository assessmentRepository;

    @Mock
    private ApplicationRepository applicationRepository;

    @Mock
    private AssessmentTypeRepository assessmentTypeRepository;

    @Mock
    private com.faction.clientportal.repository.TeamRepository teamRepository;

    @Mock
    private ReportTemplateRepository reportTemplateRepository;

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private StorageService storageService;

    @Mock
    private InlineImageService inlineImageService;

    @Mock
    private VulnerabilityRepository vulnerabilityRepository;

    @Mock
    private NotebookService notebookService;

    @Mock
    private com.faction.clientportal.repository.AssessmentChecklistRepository assessmentChecklistRepository;

    @Mock
    private com.faction.clientportal.repository.ChecklistTemplateRepository checklistTemplateRepository;

    @Mock
    private ApplicationIdConfigService applicationIdConfigService;

    @Mock
    private ApplicationService applicationService;

    @Mock
    private AccessScopeService accessScopeService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private com.faction.clientportal.service.extension.ExtensionEventService extensionEventService;

    @Mock
    private DefaultReportTemplateService defaultReportTemplateService;

    @Mock
    private SlaService slaService;

    @Mock
    private WorkflowCatalogService workflowCatalogService;

    @Mock
    private AssessmentWorkflowMoveService workflowMoveService;

    @Mock
    private com.faction.clientportal.service.email.EventNotificationEmailSender eventEmailSender;

    @Mock
    private com.faction.clientportal.service.UnavailabilitySource unavailabilitySource;

    @Mock
    private ApplicationHostLookup applicationHostLookup;

    @InjectMocks
    private AssessmentService assessmentService;

    private Assessment testAssessment;
    private Application testApplication;
    private AssessmentType testAssessmentType;
    private ReportTemplate testTemplate;
    private Organization testOrganization;
    private User testUser;

    @BeforeEach
    void setUp() {
        // These tests cover assessment behaviour, not authorization — the scope tiers have their
        // own coverage in AssessmentAccessScopeTest — so the caller always sees everything here.
        lenient().when(accessScopeService.resolveAssessmentScope(any()))
                .thenReturn(new AccessScopeService.AssessmentScope(
                        AccessScopeService.AssessmentScopeKind.UNRESTRICTED, null, null, null, null));

        // Create test organization
        testOrganization = Organization.builder()
                .id("org-1")
                .name("Test Organization")
                .description("Test Org")
                .build();

        // Create test application
        testApplication = Application.builder()
                .id("app-1")
                .name("Test Application")
                .description("Test App")
                .organizationId(testOrganization.getId())
                .stakeHolders(List.of(
                        new Stakeholder("John Doe", "john@example.com", "Product Owner"),
                        new Stakeholder("Jane Smith", "jane@example.com", "Tech Lead")
                ))
                .createdAt(LocalDateTime.now())
                .build();

        // Create test assessment type
        testAssessmentType = AssessmentType.builder()
                .id("type-1")
                .name("Penetration Test")
                .description("Security assessment")
                .createdAt(LocalDateTime.now())
                .build();

        // Create test report template
        testTemplate = ReportTemplate.builder()
                .id("template-1")
                .name("Standard Template")
                .description("Standard assessment template")
                .assessmentTypeId(testAssessmentType.getId())
                .version(1)
                .active(true)
                .userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now())
                .build();

        // Create test user
        testUser = User.builder()
                .id("user-1")
                .username("testuser")
                .email("test@example.com")
                .firstName("Test")
                .lastName("User")
                .createdAt(LocalDateTime.now())
                .build();

        // Create test assessment
        testAssessment = Assessment.builder()
                .id("assessment-1")
                .name("Test Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .reportTemplateVersion(testTemplate.getVersion())
                .templateName(testTemplate.getName())
                .status("New")
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .startDate(LocalDateTime.now())
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .scope("Test scope")
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .engagementUrls(new ArrayList<>())
                .stakeholders(new ArrayList<>())
                .createdBy("testuser")
                .createdAt(LocalDateTime.now())
                .build();

        // Stub workflow catalog service for all tests
        AssessmentWorkflow defaultConfig = AssessmentWorkflow.defaultWorkflowBuilder().build();
        lenient().when(workflowCatalogService.load()).thenReturn(WorkflowCatalog.of(List.of(defaultConfig)));
        lenient().when(workflowCatalogService.forAssessment(any())).thenReturn(defaultConfig);
    }

    private AssessmentWorkflow secondWorkflowInCatalog() {
        AssessmentWorkflow second = TestWorkflows.secondWorkflow();
        WorkflowCatalog catalog = WorkflowCatalog.of(List.of(AssessmentWorkflow.defaultWorkflowBuilder().build(), second));
        lenient().when(workflowCatalogService.load()).thenReturn(catalog);
        lenient().when(workflowCatalogService.forAssessment(any())).thenAnswer(inv -> catalog.forAssessment(inv.getArgument(0)));
        return second;
    }

    @Test
    void testCreateAssessment_Success() {
        // Given
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .startDate(LocalDateTime.now())
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .scope("Assessment scope")
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getName()).isEqualTo(testAssessment.getName());
        assertThat(result.getAssessorIds()).hasSize(1);
        assertThat(result.getEngagementManagerId()).isEqualTo(testUser.getId());
        assertThat(result.getScope()).isEqualTo("Test scope");

        verify(assessmentRepository).save(any(Assessment.class));
    }

    @Test
    void testCreateAssessment_SetsTeamId() {
        // Given
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .teamId("team-1")
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        Team team = Team.builder().id("team-1").name("Red Team").build();
        when(teamRepository.findById("team-1")).thenReturn(Optional.of(team));

        // When
        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // Then
        assertThat(result.getTeamId()).isEqualTo("team-1");
        assertThat(result.getTeamName()).isEqualTo("Red Team");
    }

    private CreateAssessmentRequest remediationRequest(String remediationManagerId) {
        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        return CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .remediationManagerId(remediationManagerId)
                .initialFieldValues(new HashMap<>())
                .build();
    }

    @Test
    void testCreateAssessment_CopiesApplicationRemediationOwner() {
        testApplication.setRemediationOwnerId("sec-lead");
        CreateAssessmentRequest request = remediationRequest("someone-else");

        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // The application's owner wins over whatever the form sent.
        assertThat(result.getRemediationManagerId()).isEqualTo("sec-lead");
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void testCreateAssessment_ApplicationWithoutOwnerAdoptsInternalPick() {
        testApplication.setRemediationOwnerId(null);
        User staff = User.builder().id("staff-1").username("staff").isInternal(true).build();
        when(userRepository.findById("staff-1")).thenReturn(Optional.of(staff));
        CreateAssessmentRequest request = remediationRequest("staff-1");

        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        assertThat(result.getRemediationManagerId()).isEqualTo("staff-1");
        assertThat(testApplication.getRemediationOwnerId()).isEqualTo("staff-1");
        verify(applicationRepository).save(testApplication);
    }

    @Test
    void testCreateAssessment_ExternalPickIsNotAdoptedByApplication() {
        testApplication.setRemediationOwnerId(null);
        User external = User.builder().id("ext-1").username("ext").isInternal(false).build();
        when(userRepository.findById("ext-1")).thenReturn(Optional.of(external));
        CreateAssessmentRequest request = remediationRequest("ext-1");

        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // Kept on the assessment as before, but never becomes the application's owner.
        assertThat(result.getRemediationManagerId()).isEqualTo("ext-1");
        assertThat(testApplication.getRemediationOwnerId()).isNull();
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void testCreateAssessment_AnnouncesInApplicationChat() {
        // Given
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then
        verify(applicationService).addSystemComment(
                eq(testApplication.getId()),
                contains("**Assessment scheduled**"),
                eq("testuser"));
    }

    @Test
    void testCreateAssessment_ApplicationNotFound() {
        // Given
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId("non-existent")
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById("non-existent"))
                .thenReturn(Optional.empty());

        // When/Then
        assertThatThrownBy(() -> assessmentService.createAssessment(request, "testuser"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Application not found");
    }

    @Test
    void testCreateAssessment_CopiesStakeholdersFromApplication() {
        // Given
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .assessorIds(List.of(testUser.getId()))
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));

        Assessment savedAssessment = Assessment.builder()
                .id("assessment-2")
                .name(request.getName())
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .reportTemplateVersion(testTemplate.getVersion())
                .templateName(testTemplate.getName())
                .status("New")
                .assessorIds(request.getAssessorIds())
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .stakeholders(List.of(
                        new Stakeholder("John Doe", "john@example.com", "Product Owner"),
                        new Stakeholder("Jane Smith", "jane@example.com", "Tech Lead")
                ))
                .createdBy("testuser")
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(savedAssessment);

        // When
        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // Then
        assertThat(result.getStakeholders()).hasSize(2);
        assertThat(result.getStakeholders().get(0).getName()).isEqualTo("John Doe");
        assertThat(result.getStakeholders().get(1).getName()).isEqualTo("Jane Smith");
    }

    @Test
    void testCreateAssessment_ResolvesApplicationByAppId() {
        // Given — no applicationId, but an appId matching an existing application
        testApplication.setAppId("ASMT-1");
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .appId("ASMT-1")
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findByAppId("ASMT-1"))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        AssessmentDto result = assessmentService.createAssessment(request, "testuser");

        // Then — resolved to the existing app, no new application created
        assertThat(result).isNotNull();
        verify(applicationRepository, never()).save(any(Application.class));
        ArgumentCaptor<Assessment> captor = ArgumentCaptor.forClass(Assessment.class);
        verify(assessmentRepository).save(captor.capture());
        assertThat(captor.getValue().getApplicationId()).isEqualTo(testApplication.getId());
    }

    @Test
    void testCreateAssessment_AutoCreatesApplicationWhenAppIdNotFound() {
        // Given — an appId that doesn't exist, plus an explicit application name
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .appId("CUSTOM-9")
                .applicationName("Brand New App")
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findByAppId("CUSTOM-9"))
                .thenReturn(Optional.empty());
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> {
                    Application app = inv.getArgument(0);
                    app.setId("new-app-id");
                    return app;
                });
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then — application auto-created with the typed appId and given name
        ArgumentCaptor<Application> appCaptor = ArgumentCaptor.forClass(Application.class);
        verify(applicationRepository).save(appCaptor.capture());
        assertThat(appCaptor.getValue().getAppId()).isEqualTo("CUSTOM-9");
        assertThat(appCaptor.getValue().getName()).isEqualTo("Brand New App");
        // Typed appId is used as-is — no generation
        verify(applicationIdConfigService, never()).generateNextAppId();
    }

    @Test
    void testCreateAssessment_AutoCreatesApplicationFromAssessmentName() {
        // Given — neither applicationId nor appId; assessment name doubles as app name
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Quarterly Pentest")
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationIdConfigService.isEnabled()).thenReturn(true);
        when(applicationIdConfigService.generateNextAppId()).thenReturn("ASMT-7");
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> {
                    Application app = inv.getArgument(0);
                    app.setId("new-app-id");
                    return app;
                });
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then — application auto-created with generated appId and assessment name
        ArgumentCaptor<Application> appCaptor = ArgumentCaptor.forClass(Application.class);
        verify(applicationRepository).save(appCaptor.capture());
        assertThat(appCaptor.getValue().getAppId()).isEqualTo("ASMT-7");
        assertThat(appCaptor.getValue().getName()).isEqualTo("Quarterly Pentest");
    }

    @Test
    void testCreateAssessment_NoAppIdGeneratedWhenConfigDisabled() {
        // Given — auto-creation path with appId generation disabled
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Quarterly Pentest")
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationIdConfigService.isEnabled()).thenReturn(false);
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(inv -> {
                    Application app = inv.getArgument(0);
                    app.setId("new-app-id");
                    return app;
                });
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then — application created without an appId
        ArgumentCaptor<Application> appCaptor = ArgumentCaptor.forClass(Application.class);
        verify(applicationRepository).save(appCaptor.capture());
        assertThat(appCaptor.getValue().getAppId()).isNull();
        verify(applicationIdConfigService, never()).generateNextAppId();
    }

    @Test
    void testCreateAssessment_ThrowsWhenNoApplicationAndNoName() {
        // Given — nothing to resolve or create an application from
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        // When/Then
        assertThatThrownBy(() -> assessmentService.createAssessment(request, "testuser"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("applicationId or appId");
        verify(assessmentRepository, never()).save(any(Assessment.class));
    }

    @Test
    void testUpdateAssessment_ChangesApplication() {
        // Given — an assessment being moved to a different application
        Application newApplication = Application.builder()
                .id("app-2")
                .name("Other Application")
                .organizationId("org-2")
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(applicationRepository.findById("app-2"))
                .thenReturn(Optional.of(newApplication));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .applicationId("app-2")
                .build();

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then — application changed and organization follows the new app
        ArgumentCaptor<Assessment> captor = ArgumentCaptor.forClass(Assessment.class);
        verify(assessmentRepository).save(captor.capture());
        assertThat(captor.getValue().getApplicationId()).isEqualTo("app-2");
        assertThat(captor.getValue().getOrganizationId()).isEqualTo("org-2");
    }

    @Test
    void testUpdateAssessment_UnknownApplicationRejected() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(applicationRepository.findById("missing-app"))
                .thenReturn(Optional.empty());

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .applicationId("missing-app")
                .build();

        // When/Then
        assertThatThrownBy(() -> assessmentService.updateAssessment(testAssessment.getId(), request, "testuser"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Application not found");
        verify(assessmentRepository, never()).save(any(Assessment.class));
    }

    @Test
    void testUpdateAssessment_ChangesTeam() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .teamId("team-2")
                .build();

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then
        ArgumentCaptor<Assessment> captor = ArgumentCaptor.forClass(Assessment.class);
        verify(assessmentRepository).save(captor.capture());
        assertThat(captor.getValue().getTeamId()).isEqualTo("team-2");
    }

    @Test
    void testUpdateAssessment_ClearsTeamWhenBlank() {
        // Given — an assessment previously assigned to a team
        testAssessment.setTeamId("team-1");
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .teamId("")
                .build();

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then — an explicit blank value unassigns the team
        ArgumentCaptor<Assessment> captor = ArgumentCaptor.forClass(Assessment.class);
        verify(assessmentRepository).save(captor.capture());
        assertThat(captor.getValue().getTeamId()).isNull();
    }

    @Test
    void testGetMetrics_Success() {
        // Given — assessments across the default workflow's statuses, for findAll()
        List<Assessment> allAssessments = new ArrayList<>();
        for (int i = 0; i < 5; i++) allAssessments.add(Assessment.builder().id("n-" + i).status("New").fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build());
        for (int i = 0; i < 3; i++) allAssessments.add(Assessment.builder().id("t-" + i).status("Testing").fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build());
        for (int i = 0; i < 2; i++) allAssessments.add(Assessment.builder().id("r-" + i).status("Reporting").fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build());
        for (int i = 0; i < 4; i++) allAssessments.add(Assessment.builder().id("c-" + i).status("Completed").fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build());

        when(assessmentRepository.findAll()).thenReturn(allAssessments);

        Assessment pastDueAssessment = Assessment.builder()
                .id("past-due-1")
                .name("Past Due Assessment")
                .applicationId(testApplication.getId())
                .organizationId(testOrganization.getId())
                .status("Testing")
                .plannedEndDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();
        Assessment completedLate = Assessment.builder()
                .id("past-due-2")
                .status("Completed")
                .plannedEndDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findPastDue(any(LocalDateTime.class)))
                .thenReturn(List.of(pastDueAssessment, completedLate));

        // When
        AssessmentMetricsDto metrics = assessmentService.getMetrics(null);

        // Then — counted per configured status; a completed assessment is never past due
        assertThat(metrics.getTotalCount()).isEqualTo(14L);
        assertThat(metrics.getStatusCounts())
                .containsEntry("New", 5L)
                .containsEntry("Testing", 3L)
                .containsEntry("Reporting", 2L)
                .containsEntry("Completed", 4L)
                .hasSize(4);
        assertThat(metrics.getPastDueCount()).isEqualTo(1L);
    }

    @Test
    void testGetMetrics_WithOrganizationFilter() {
        // Given — two assessments in org-1, one in another org
        String orgId = testOrganization.getId();
        Assessment a1 = Assessment.builder().id("m1").status("New").organizationId(orgId).fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build();
        Assessment a2 = Assessment.builder().id("m2").status("New").organizationId(orgId).fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build();
        Assessment a3 = Assessment.builder().id("m3").status("Testing").organizationId(orgId).fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build();
        Assessment other = Assessment.builder().id("m4").status("New").organizationId("other-org").fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).createdAt(LocalDateTime.now()).build();

        when(assessmentRepository.findAll()).thenReturn(List.of(a1, a2, a3, other));
        when(assessmentRepository.findPastDue(any(LocalDateTime.class))).thenReturn(List.of());

        // When
        AssessmentMetricsDto metrics = assessmentService.getMetrics(orgId);

        // Then — only the 3 assessments in org-1 are counted
        assertThat(metrics.getTotalCount()).isEqualTo(3L);
        assertThat(metrics.getStatusCounts()).containsEntry("New", 2L).containsEntry("Testing", 1L).hasSize(2);
        assertThat(metrics.getPastDueCount()).isEqualTo(0L);
    }

    @Test
    void testDetectConflicts_Found() {
        // Given
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);
        List<String> assessorIds = List.of(testUser.getId());

        Assessment conflictingAssessment = Assessment.builder()
                .id("conflict-1")
                .name("Conflicting Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("Testing")
                .assessorIds(assessorIds)
                .startDate(start.plusDays(2))
                .plannedEndDate(start.plusDays(5))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findConflictingByAssessors(
                anyString(), eq(start), eq(end)))
                .thenReturn(List.of(conflictingAssessment));

        // When
        List<AssessmentDto> conflicts = assessmentService.detectConflicts(
                null, assessorIds, start, end);

        // Then
        assertThat(conflicts).hasSize(1);
        assertThat(conflicts.get(0).getName()).isEqualTo("Conflicting Assessment");
        // A conflict warning shows no hosts, so it makes no host lookup.
        verifyNoInteractions(applicationHostLookup);
    }

    @Test
    void testDetectConflicts_ExcludesCurrentAssessment() {
        // Given
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);
        List<String> assessorIds = List.of(testUser.getId());

        when(assessmentRepository.findConflictingByAssessors(
                anyString(), eq(start), eq(end)))
                .thenReturn(List.of(testAssessment));

        // When - passing same assessment ID should exclude it
        List<AssessmentDto> conflicts = assessmentService.detectConflicts(
                testAssessment.getId(), assessorIds, start, end);

        // Then
        assertThat(conflicts).isEmpty();
    }

    @Test
    void testDetectConflicts_NoConflicts() {
        // Given
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);
        List<String> assessorIds = List.of(testUser.getId());

        when(assessmentRepository.findConflictingByAssessors(
                anyString(), eq(start), eq(end)))
                .thenReturn(List.of());

        // When
        List<AssessmentDto> conflicts = assessmentService.detectConflicts(
                null, assessorIds, start, end);

        // Then
        assertThat(conflicts).isEmpty();
    }

    // ── Assessor availability ────────────────────────────────────────────────────
    //
    // detectConflicts answers "do the assessors I already picked clash?". These cover the
    // question asked before picking: of everyone who could be assigned, who is free? The
    // difference that matters is that a free candidate must still come back — an answer
    // that only lists busy people cannot annotate a picker.

    /** An assessment in the window, with whichever assessors the test needs on it. */
    private Assessment booking(String id, String name, LocalDateTime start, List<String> assessorIds) {
        return Assessment.builder()
                .id(id)
                .name(name)
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("Testing")
                .assessorIds(assessorIds)
                .startDate(start.plusDays(2))
                .plannedEndDate(start.plusDays(5))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();
    }

    @Test
    void availability_reportsAFreeCandidateRatherThanOmittingThem() {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of());

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                null, List.of("alice", "bob"), start, end);

        assertThat(availability).extracting(AssessorAvailabilityDto::getUserId)
                .containsExactly("alice", "bob");
        assertThat(availability).allSatisfy(a -> {
            assertThat(a.isBusy()).isFalse();
            assertThat(a.getConflicts()).isEmpty();
        });
    }

    @Test
    void availability_saysWhatABusyCandidateIsBusyWith() {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(booking("a-1", "Acme Q3 Retest", start, List.of("alice"))));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                null, List.of("alice"), start, end);

        assertThat(availability).hasSize(1);
        assertThat(availability.get(0).isBusy()).isTrue();
        assertThat(availability.get(0).getConflicts())
                .extracting(AssessorAvailabilityDto.ConflictingAssessment::getName)
                .containsExactly("Acme Q3 Retest");
        assertThat(availability.get(0).getConflicts().get(0).getStartDate())
                .isEqualTo(start.plusDays(2));
    }

    @Test
    void availability_doesNotAttributeAnAssessmentToAssessorsNobodyAskedAbout() {
        // The query matches an assessment if ANY of its assessors was asked about, so a
        // returned assessment carries assessors outside the candidate list. Attributing it to
        // them would mark people busy who were never part of the question — and, because the
        // frontend keys the annotation by user id, would annotate whoever that id belongs to.
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(booking("a-1", "Shared", start, List.of("alice", "bob"))));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                null, List.of("alice", "carol"), start, end);

        assertThat(availability).extracting(AssessorAvailabilityDto::getUserId)
                .containsExactly("alice", "carol");
        assertThat(availability.get(0).isBusy()).isTrue();
        assertThat(availability.get(1).isBusy()).isFalse();
    }

    @Test
    void availability_doesNotMakeAnAssessmentsOwnAssessorsBusyWhenEditingIt() {
        // Otherwise moving the dates of an existing assessment reports everyone already on it
        // as unavailable for it.
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(booking("being-edited", "This one", start, List.of("alice"))));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                "being-edited", List.of("alice"), start, end);

        assertThat(availability).hasSize(1);
        assertThat(availability.get(0).isBusy()).isFalse();
    }

    @Test
    void availability_collectsEveryClashNotJustTheFirst() {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);

        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(
                        booking("a-1", "First", start, List.of("alice")),
                        booking("a-2", "Second", start, List.of("alice"))));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                null, List.of("alice"), start, end);

        assertThat(availability.get(0).getConflicts())
                .extracting(AssessorAvailabilityDto.ConflictingAssessment::getName)
                .containsExactly("First", "Second");
    }

    @Test
    void availability_isEmptyWithoutBothDatesOrAnyCandidate() {
        // The screen asks on every date edit, including the half-filled states on the way to a
        // complete range. None of those should reach the database.
        LocalDateTime start = LocalDateTime.now();

        assertThat(assessmentService.getAssessorAvailability(null, List.of("alice"), start, null)).isEmpty();
        assertThat(assessmentService.getAssessorAvailability(null, List.of("alice"), null, start)).isEmpty();
        assertThat(assessmentService.getAssessorAvailability(null, List.of(), start, start.plusDays(1))).isEmpty();
        assertThat(assessmentService.getAssessorAvailability(null, null, start, start.plusDays(1))).isEmpty();

        verify(assessmentRepository, never()).findConflictingByAssessors(anyString(), any(), any());
    }

    @Test
    void availability_marksACandidateBusyWhenUnavailable() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 28, 0, 0);
        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of());
        when(unavailabilitySource.find(List.of("alice", "bob"), start.toLocalDate(), end.toLocalDate()))
                .thenReturn(List.of(new UnavailabilityDto("alice", LocalDate.of(2026, 12, 25),
                        LocalDate.of(2026, 12, 25), UnavailabilityDto.Kind.HOLIDAY, "Christmas Day", null)));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                null, List.of("alice", "bob"), start, end);

        assertThat(availability.get(0).isBusy()).isTrue();
        assertThat(availability.get(0).getConflicts()).isEmpty();
        assertThat(availability.get(0).getUnavailable())
                .extracting(UnavailabilityDto::label).containsExactly("Christmas Day");
        assertThat(availability.get(1).isBusy()).isFalse();
        assertThat(availability.get(1).getUnavailable()).isEmpty();
    }

    @Test
    void availability_withNoUnavailabilitySourceDataIsUnchanged() {
        // The open source edition's source returns nothing; busy must mean exactly what it did.
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusDays(7);
        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(booking("a-1", "Acme Q3 Retest", start, List.of("alice"))));

        List<AssessorAvailabilityDto> availability = assessmentService.getAssessorAvailability(
                "a-1", List.of("alice"), start, end);

        // "a-1" is the assessment being edited: it never conflicts with itself.
        assertThat(availability.get(0).isBusy()).isFalse();
        assertThat(availability.get(0).getUnavailable()).isEmpty();

        // A real clash with another assessment still makes them busy, with nothing unavailable.
        when(assessmentRepository.findConflictingByAssessors(anyString(), eq(start), eq(end)))
                .thenReturn(List.of(booking("a-1", "Acme Q3 Retest", start, List.of("alice")),
                        booking("a-2", "Globex Pentest", start, List.of("alice"))));

        List<AssessorAvailabilityDto> clashing = assessmentService.getAssessorAvailability(
                "a-1", List.of("alice"), start, end);

        assertThat(clashing.get(0).isBusy()).isTrue();
        assertThat(clashing.get(0).getConflicts())
                .extracting(AssessorAvailabilityDto.ConflictingAssessment::getName)
                .containsExactly("Globex Pentest");
        assertThat(clashing.get(0).getUnavailable()).isEmpty();
    }

    @Test
    void testGetAssessmentsByDateRange_Success() {
        // Given
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusMonths(1);
        Pageable pageable = PageRequest.of(0, 10);

        Page<Assessment> assessmentPage = new PageImpl<>(
                List.of(testAssessment),
                pageable,
                1
        );

        when(assessmentRepository.findByDateRange(eq(start), eq(end), eq(pageable)))
                .thenReturn(assessmentPage);

        // When
        Page<AssessmentDto> result = assessmentService.getAssessmentsByDateRange(
                start, end, pageable);

        // Then
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent().get(0).getName()).isEqualTo(testAssessment.getName());
    }

    @Test
    void rows_CarryTheApplicationsPrimaryHostAndCount() {
        // A page of three assessments on three applications: two with entries, one without.
        List<Assessment> page = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            page.add(Assessment.builder().id("hosted-" + i).name("Assessment " + i)
                    .applicationId("host-app-" + i).status("New").createdAt(LocalDateTime.now())
                    .build());
        }
        Pageable pageable = PageRequest.of(0, 10);
        when(assessmentRepository.findByDateRange(any(), any(), eq(pageable)))
                .thenReturn(new PageImpl<>(page, pageable, 3));
        when(applicationHostLookup.forApplications(any())).thenReturn(java.util.Map.of(
                "host-app-1", new ApplicationHostLookup.HostSummary("a.example.com", 2),
                "host-app-2", new ApplicationHostLookup.HostSummary("b.example.com", 1)));

        Page<AssessmentDto> result = assessmentService.getAssessmentsByDateRange(
                LocalDateTime.now(), LocalDateTime.now().plusDays(1), pageable);

        assertThat(result.getContent()).extracting(AssessmentDto::getApplicationPrimaryHost)
                .containsExactly("a.example.com", "b.example.com", null);
        assertThat(result.getContent()).extracting(AssessmentDto::getApplicationHostCount)
                .containsExactly(2, 1, null);
        // One lookup for the whole page, with every application on it.
        ArgumentCaptor<java.util.Collection<String>> ids = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(applicationHostLookup, times(1)).forApplications(ids.capture());
        assertThat(ids.getValue()).containsExactlyInAnyOrder("host-app-1", "host-app-2", "host-app-3");
    }

    @Test
    void getAssessment_CarriesTheApplicationsPrimaryHostAndCount() {
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(applicationHostLookup.forApplications(any())).thenReturn(java.util.Map.of(
                testApplication.getId(), new ApplicationHostLookup.HostSummary("a.example.com", 2)));

        AssessmentDto result = assessmentService.getAssessment(testAssessment.getId());

        assertThat(result.getApplicationPrimaryHost()).isEqualTo("a.example.com");
        assertThat(result.getApplicationHostCount()).isEqualTo(2);
        verify(applicationHostLookup, times(1)).forApplications(any());
    }

    @Test
    void testExportToCsv_Success() {
        // Given
        List<AssessmentDto> assessments = List.of(
                AssessmentDto.fromEntity(testAssessment)
        );

        // When
        String csv = assessmentService.exportToCsv(assessments);

        // Then
        assertThat(csv).isNotBlank();
        assertThat(csv).contains("ID,Name,Status");
        assertThat(csv).contains(testAssessment.getId());
        assertThat(csv).contains(testAssessment.getName());
        assertThat(csv).contains("New");
    }

    @Test
    void testExportToCsv_HandlesSpecialCharacters() {
        // Given
        Assessment assessmentWithComma = Assessment.builder()
                .id("special-1")
                .name("Assessment, with comma")
                .applicationId("app, with comma")
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("New")
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdBy("user\"with\"quotes")
                .createdAt(LocalDateTime.now())
                .build();

        List<AssessmentDto> assessments = List.of(
                AssessmentDto.fromEntity(assessmentWithComma)
        );

        // When
        String csv = assessmentService.exportToCsv(assessments);

        // Then
        assertThat(csv).contains("\"Assessment, with comma\"");
        assertThat(csv).contains("\"app, with comma\"");
        assertThat(csv).contains("\"user\"\"with\"\"quotes\"");
    }

    @Test
    void testUpdateAssessment_Success() {
        // Given
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .name("Updated Assessment")
                .status("Testing")
                .assessorIds(List.of(testUser.getId(), "user-2"))
                .remediationManagerId("user-3")
                .scope("Updated scope")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));

        Assessment updatedAssessment = Assessment.builder()
                .id(testAssessment.getId())
                .name("Updated Assessment")
                .applicationId(testAssessment.getApplicationId())
                .assessmentTypeId(testAssessment.getAssessmentTypeId())
                .organizationId(testAssessment.getOrganizationId())
                .reportTemplateId(testAssessment.getReportTemplateId())
                .reportTemplateVersion(testAssessment.getReportTemplateVersion())
                .status("Testing")
                .assessorIds(List.of(testUser.getId(), "user-2"))
                .remediationManagerId("user-3")
                .scope("Updated scope")
                .fieldDefinitions(testAssessment.getFieldDefinitions())
                .fieldValues(testAssessment.getFieldValues())
                .createdBy(testAssessment.getCreatedBy())
                .createdAt(testAssessment.getCreatedAt())
                .updatedAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(updatedAssessment);

        // When
        AssessmentDto result = assessmentService.updateAssessment(
                testAssessment.getId(), request, "testuser");

        // Then
        assertThat(result.getName()).isEqualTo("Updated Assessment");
        assertThat(result.getStatus()).isEqualTo("Testing");
        assertThat(result.getAssessorIds()).hasSize(2);
        assertThat(result.getRemediationManagerId()).isEqualTo("user-3");
        assertThat(result.getScope()).isEqualTo("Updated scope");

        verify(assessmentRepository).save(any(Assessment.class));
    }

    @Test
    void testUpdateAssessment_CompletionAnnouncedInApplicationChat() {
        // Given
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Completed")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(List.of());
        when(assessmentChecklistRepository.findByAssessmentId(testAssessment.getId()))
                .thenReturn(List.of());

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then
        verify(applicationService).addSystemComment(
                eq(testApplication.getId()),
                contains("**Assessment completed**"),
                eq("testuser"));
    }

    @Test
    void testUpdateAssessment_NonCompletionStatusChangeNotAnnounced() {
        // Given
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Testing")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then
        verify(applicationService, never()).addSystemComment(any(), any(), any());
    }

    @Test
    void testUpdateAssessment_NotFound() {
        // Given
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .name("Updated Assessment")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull("non-existent"))
                .thenReturn(Optional.empty());

        // When/Then
        assertThatThrownBy(() -> assessmentService.updateAssessment(
                "non-existent", request, "testuser"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void testDeleteAssessment_Success() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));

        Assessment deletedAssessment = Assessment.builder()
                .id(testAssessment.getId())
                .name(testAssessment.getName())
                .applicationId(testAssessment.getApplicationId())
                .assessmentTypeId(testAssessment.getAssessmentTypeId())
                .organizationId(testAssessment.getOrganizationId())
                .reportTemplateId(testAssessment.getReportTemplateId())
                .status(testAssessment.getStatus())
                .fieldDefinitions(testAssessment.getFieldDefinitions())
                .fieldValues(testAssessment.getFieldValues())
                .createdAt(testAssessment.getCreatedAt())
                .deletedAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(deletedAssessment);

        // When
        assessmentService.deleteAssessment(testAssessment.getId(), "testuser");

        // Then
        verify(assessmentRepository).save(argThat(assessment ->
                assessment.getDeletedAt() != null
        ));
    }

    @Test
    void testDeleteAssessment_NotFound() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull("non-existent"))
                .thenReturn(Optional.empty());

        // When/Then
        assertThatThrownBy(() -> assessmentService.deleteAssessment(
                "non-existent", "testuser"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void testGetAssessment_Success() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));

        // When
        AssessmentDto result = assessmentService.getAssessment(testAssessment.getId());

        // Then
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(testAssessment.getId());
        assertThat(result.getName()).isEqualTo(testAssessment.getName());
    }

    @Test
    void testGetAssessment_NotFound() {
        // Given
        when(assessmentRepository.findByIdAndDeletedAtIsNull("non-existent"))
                .thenReturn(Optional.empty());

        // When/Then
        assertThatThrownBy(() -> assessmentService.getAssessment("non-existent"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void testMigrateAssessorId_FromSingleToList() {
        // Given - Assessment with legacy assessorId field
        Assessment legacyAssessment = Assessment.builder()
                .id("legacy-1")
                .name("Legacy Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("New")
                .assessorId(testUser.getId())
                .assessorIds(null) // Legacy has null list
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(legacyAssessment.getId()))
                .thenReturn(Optional.of(legacyAssessment));
        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(userRepository.findById(testUser.getId()))
                .thenReturn(Optional.of(testUser));

        // When
        AssessmentDto result = assessmentService.getAssessment(legacyAssessment.getId());

        // Then
        // getAssessment now performs migration and enrichment
        // Legacy assessorId is migrated to assessorIds array
        assertThat(result.getAssessorId()).isEqualTo(testUser.getId());
        assertThat(result.getAssessorIds()).containsExactly(testUser.getId()); // Migration performed
        assertThat(result.getApplicationName()).isEqualTo(testApplication.getName()); // Enriched
        assertThat(result.getAssessmentTypeName()).isEqualTo(testAssessmentType.getName()); // Enriched
    }

    @Test
    void testGetAssessment_EnrichesAppId() {
        // Given — the app resolution the Create/Edit Assessment page relies on to
        // populate Application Id/Name without a separate applications:read call
        testApplication.setAppId("ASMT-1");
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));

        // When
        AssessmentDto result = assessmentService.getAssessment(testAssessment.getId());

        // Then
        assertThat(result.getAppId()).isEqualTo("ASMT-1");
        assertThat(result.getApplicationName()).isEqualTo(testApplication.getName());
    }

    @Test
    void testIsPastDue_Calculation() {
        // Given - Past due assessment
        Assessment pastDueAssessment = Assessment.builder()
                .id("pastdue-1")
                .name("Past Due Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("Testing")
                .plannedEndDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(pastDueAssessment.getId()))
                .thenReturn(Optional.of(pastDueAssessment));

        // When
        AssessmentDto result = assessmentService.getAssessment(pastDueAssessment.getId());

        // Then
        assertThat(result.getIsPastDue()).isTrue();
    }

    @Test
    void testIsPastDue_FutureDate() {
        // Given - Future assessment
        Assessment futureAssessment = Assessment.builder()
                .id("future-1")
                .name("Future Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("Testing")
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(futureAssessment.getId()))
                .thenReturn(Optional.of(futureAssessment));

        // When
        AssessmentDto result = assessmentService.getAssessment(futureAssessment.getId());

        // Then
        assertThat(result.getIsPastDue()).isFalse();
    }

    // ── FieldScope tests ────────────────────────────────────────────────────

    @Test
    void testUserDefinedField_DefaultScopeIsAssessment() {
        // When - build without specifying scope
        UserDefinedField field = UserDefinedField.builder()
                .id("field-1")
                .variableName("executive_summary")
                .displayName("Executive Summary")
                .fieldType(FieldType.STRING)
                .build();

        // Then - scope should default to ASSESSMENT
        assertThat(field.getFieldScope()).isEqualTo(FieldScope.ASSESSMENT);
    }

    @Test
    void testUserDefinedField_VulnerabilityScopeCanBeSet() {
        // When - explicitly set scope to VULNERABILITY
        UserDefinedField field = UserDefinedField.builder()
                .id("field-2")
                .variableName("cvss_notes")
                .displayName("CVSS Notes")
                .fieldType(FieldType.RICH_TEXT)
                .fieldScope(FieldScope.VULNERABILITY)
                .build();

        // Then
        assertThat(field.getFieldScope()).isEqualTo(FieldScope.VULNERABILITY);
    }

    @Test
    void testCreateAssessment_OnlySnapshotsAssessmentScopedFields() {
        // Given - template with one ASSESSMENT field and one VULNERABILITY field
        UserDefinedField assessmentField = UserDefinedField.builder()
                .id("field-1")
                .variableName("executive_summary")
                .displayName("Executive Summary")
                .fieldType(FieldType.RICH_TEXT)
                .fieldScope(FieldScope.ASSESSMENT)
                .build();

        UserDefinedField vulnerabilityField = UserDefinedField.builder()
                .id("field-2")
                .variableName("cvss_justification")
                .displayName("CVSS Justification")
                .fieldType(FieldType.STRING)
                .fieldScope(FieldScope.VULNERABILITY)
                .build();

        ReportTemplate mixedTemplate = ReportTemplate.builder()
                .id("template-mixed")
                .name("Mixed Fields Template")
                .assessmentTypeId(testAssessmentType.getId())
                .version(1)
                .active(true)
                .userDefinedFields(List.of(assessmentField, vulnerabilityField))
                .createdAt(LocalDateTime.now())
                .build();

        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(mixedTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(mixedTemplate.getId()))
                .thenReturn(Optional.of(mixedTemplate));

        ArgumentCaptor<Assessment> savedCaptor = ArgumentCaptor.forClass(Assessment.class);
        when(assessmentRepository.save(savedCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then - snapshot must contain only the ASSESSMENT-scoped field
        Assessment saved = savedCaptor.getValue();
        assertThat(saved.getFieldDefinitions()).hasSize(1);
        assertThat(saved.getFieldDefinitions().get(0).getVariableName()).isEqualTo("executive_summary");
        assertThat(saved.getFieldDefinitions().get(0).getFieldScope()).isEqualTo(FieldScope.ASSESSMENT);
    }

    @Test
    void testCreateAssessment_ExcludesVulnerabilityScopedFieldsFromSnapshot() {
        // Given - template with only VULNERABILITY-scoped fields
        UserDefinedField vulnField = UserDefinedField.builder()
                .id("field-vuln")
                .variableName("proof_of_concept")
                .displayName("Proof of Concept")
                .fieldType(FieldType.RICH_TEXT)
                .fieldScope(FieldScope.VULNERABILITY)
                .build();

        ReportTemplate vulnOnlyTemplate = ReportTemplate.builder()
                .id("template-vuln")
                .name("Vulnerability-Only Template")
                .assessmentTypeId(testAssessmentType.getId())
                .version(1)
                .active(true)
                .userDefinedFields(List.of(vulnField))
                .createdAt(LocalDateTime.now())
                .build();

        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(vulnOnlyTemplate.getId())
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(vulnOnlyTemplate.getId()))
                .thenReturn(Optional.of(vulnOnlyTemplate));

        ArgumentCaptor<Assessment> savedCaptor = ArgumentCaptor.forClass(Assessment.class);
        when(assessmentRepository.save(savedCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.createAssessment(request, "testuser");

        // Then - snapshot must be empty; VULNERABILITY fields are not snapshotted
        Assessment saved = savedCaptor.getValue();
        assertThat(saved.getFieldDefinitions()).isEmpty();
    }

    @Test
    void testSyncFieldDefinitions_OnlyIncludesAssessmentScopedFields() {
        // Given - assessment is behind template version; template has mixed-scope fields
        UserDefinedField assessmentField = UserDefinedField.builder()
                .id("field-1")
                .variableName("executive_summary")
                .displayName("Executive Summary")
                .fieldType(FieldType.RICH_TEXT)
                .fieldScope(FieldScope.ASSESSMENT)
                .build();

        UserDefinedField vulnerabilityField = UserDefinedField.builder()
                .id("field-2")
                .variableName("cvss_justification")
                .displayName("CVSS Justification")
                .fieldType(FieldType.STRING)
                .fieldScope(FieldScope.VULNERABILITY)
                .build();

        ReportTemplate updatedTemplate = ReportTemplate.builder()
                .id("template-1")
                .name("Updated Template")
                .assessmentTypeId(testAssessmentType.getId())
                .version(2) // newer than assessment version
                .active(true)
                .userDefinedFields(List.of(assessmentField, vulnerabilityField))
                .createdAt(LocalDateTime.now())
                .build();

        Assessment staleAssessment = Assessment.builder()
                .id("stale-1")
                .name("Stale Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(updatedTemplate.getId())
                .reportTemplateVersion(1) // behind template
                .templateName(updatedTemplate.getName())
                .status("Testing")
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(staleAssessment.getId()))
                .thenReturn(Optional.of(staleAssessment));
        when(reportTemplateRepository.findById(updatedTemplate.getId()))
                .thenReturn(Optional.of(updatedTemplate));

        ArgumentCaptor<Assessment> savedCaptor = ArgumentCaptor.forClass(Assessment.class);
        when(assessmentRepository.save(savedCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        // When - getAssessment triggers syncFieldDefinitionsIfNeeded
        assessmentService.getAssessment(staleAssessment.getId());

        // Then - only ASSESSMENT-scoped field synced; VULNERABILITY field excluded
        Assessment synced = savedCaptor.getValue();
        assertThat(synced.getFieldDefinitions()).hasSize(1);
        assertThat(synced.getFieldDefinitions().get(0).getVariableName()).isEqualTo("executive_summary");
        assertThat(synced.getFieldDefinitions().get(0).getFieldScope()).isEqualTo(FieldScope.ASSESSMENT);
        assertThat(synced.getReportTemplateVersion()).isEqualTo(2);
    }

    @Test
    void testGetAssessment_backfillsTemplateFileFromLiveTemplate() {
        // Given - assessment snapshotted before a DOCX was uploaded to the template
        ReportTemplate templateWithFile = ReportTemplate.builder()
                .id("template-1")
                .name("Template With File")
                .assessmentTypeId(testAssessmentType.getId())
                .version(1)
                .active(true)
                .templateFileId("report-templates/template-1/report.docx")
                .css("h1 { color: red; }")
                .font("Georgia")
                .userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now())
                .build();

        Assessment noFileAssessment = Assessment.builder()
                .id("nofile-1")
                .name("Assessment Without File Snapshot")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(templateWithFile.getId())
                .reportTemplateVersion(1) // same version — only the file sync should fire
                .templateFileId(null)
                .status("Testing")
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(noFileAssessment.getId()))
                .thenReturn(Optional.of(noFileAssessment));
        when(reportTemplateRepository.findById(templateWithFile.getId()))
                .thenReturn(Optional.of(templateWithFile));

        ArgumentCaptor<Assessment> savedCaptor = ArgumentCaptor.forClass(Assessment.class);
        when(assessmentRepository.save(savedCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.getAssessment(noFileAssessment.getId());

        // Then - the live template's file id and css are synced onto the assessment
        Assessment synced = savedCaptor.getValue();
        assertThat(synced.getTemplateFileId()).isEqualTo("report-templates/template-1/report.docx");
        assertThat(synced.getTemplateCss()).isEqualTo("h1 { color: red; }");
        assertThat(synced.getTemplateFont()).isEqualTo("Georgia");
    }

    @Test
    void testIsPastDue_CompletedStatus() {
        // Given - Completed but past end date
        Assessment completedAssessment = Assessment.builder()
                .id("completed-1")
                .name("Completed Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .organizationId(testOrganization.getId())
                .reportTemplateId(testTemplate.getId())
                .status("Completed")
                .plannedEndDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(completedAssessment.getId()))
                .thenReturn(Optional.of(completedAssessment));

        // When
        AssessmentDto result = assessmentService.getAssessment(completedAssessment.getId());

        // Then
        assertThat(result.getIsPastDue()).isFalse();
    }

    @Test
    void testUpdateAssessment_SetsOpenedAtOnVulnsWhenFinalized() {
        // Given - assessment transitions from New to Completed
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Completed")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(assessmentChecklistRepository.findByAssessmentId(testAssessment.getId()))
                .thenReturn(List.of());

        Vulnerability v1 = Vulnerability.builder().id("v-1").assessmentId(testAssessment.getId())
                .name("SQLi").severity(VulnerabilitySeverity.CRITICAL).build();
        Vulnerability v2 = Vulnerability.builder().id("v-2").assessmentId(testAssessment.getId())
                .name("XSS").severity(VulnerabilitySeverity.HIGH).openedAt(LocalDateTime.now().minusDays(1)).build();

        when(vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(List.of(v1, v2));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Vulnerability>> savedVulnsCaptor = ArgumentCaptor.forClass(List.class);
        when(vulnerabilityRepository.saveAll(savedVulnsCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then - v1 (no openedAt) must now have it set; v2 must be unchanged
        List<Vulnerability> saved = savedVulnsCaptor.getValue();
        Vulnerability savedV1 = saved.stream().filter(v -> v.getId().equals("v-1")).findFirst().orElseThrow();
        Vulnerability savedV2 = saved.stream().filter(v -> v.getId().equals("v-2")).findFirst().orElseThrow();
        assertThat(savedV1.getOpenedAt()).isNotNull();
        assertThat(savedV2.getOpenedAt()).isEqualTo(v2.getOpenedAt());
    }

    @Test
    void testUpdateAssessment_SeedsRemediationOwnerFromTheRemediationManagerOnFinalize() {
        // The person picked as remediation manager when the assessment was scheduled becomes
        // each newly opened finding's remediation owner, and joins its discussion.
        testAssessment.setRemediationManagerId("user-rem");

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Completed")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(assessmentChecklistRepository.findByAssessmentId(testAssessment.getId()))
                .thenReturn(List.of());

        User manager = new User();
        manager.setId("user-rem");
        manager.setUsername("rmanager");
        when(userRepository.findById("user-rem")).thenReturn(Optional.of(manager));

        Vulnerability fresh = Vulnerability.builder().id("v-1").assessmentId(testAssessment.getId())
                .name("SQLi").severity(VulnerabilitySeverity.CRITICAL)
                .subscribers(new ArrayList<>()).build();
        // Already open and already reassigned — a later finalization must not overwrite that.
        Vulnerability reassigned = Vulnerability.builder().id("v-2").assessmentId(testAssessment.getId())
                .name("XSS").severity(VulnerabilitySeverity.HIGH)
                .openedAt(LocalDateTime.now().minusDays(1))
                .remediationOwnerId("someone-else")
                .subscribers(new ArrayList<>()).build();

        when(vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(List.of(fresh, reassigned));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Vulnerability>> savedVulnsCaptor = ArgumentCaptor.forClass(List.class);
        when(vulnerabilityRepository.saveAll(savedVulnsCaptor.capture()))
                .thenAnswer(inv -> inv.getArgument(0));

        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        List<Vulnerability> saved = savedVulnsCaptor.getValue();
        Vulnerability savedFresh = saved.stream().filter(v -> v.getId().equals("v-1")).findFirst().orElseThrow();
        Vulnerability savedReassigned = saved.stream().filter(v -> v.getId().equals("v-2")).findFirst().orElseThrow();

        assertThat(savedFresh.getRemediationOwnerId()).isEqualTo("user-rem");
        assertThat(savedFresh.getSubscribers()).containsExactly("rmanager");
        assertThat(savedReassigned.getRemediationOwnerId()).isEqualTo("someone-else");
    }

    @Test
    void testUpdateAssessment_DoesNotSetOpenedAtWhenAlreadyCompleted() {
        // Given - assessment is already Completed, status stays Completed
        Assessment alreadyCompleted = Assessment.builder()
                .id(testAssessment.getId())
                .name(testAssessment.getName())
                .applicationId(testAssessment.getApplicationId())
                .assessmentTypeId(testAssessment.getAssessmentTypeId())
                .organizationId(testAssessment.getOrganizationId())
                .reportTemplateId(testAssessment.getReportTemplateId())
                .reportTemplateVersion(testAssessment.getReportTemplateVersion())
                .status("Completed")
                .completedDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(testAssessment.getCreatedAt())
                .build();

        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Completed")
                .build();

        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(alreadyCompleted));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        // Then - vulnerabilityRepository.saveAll should NOT have been called
        verify(vulnerabilityRepository, never()).saveAll(any());
    }

    /**
     * The Unassigned tab shows while some finding is not filed under one of the assessment's
     * sections. Without sections the count is not even asked for — every finding is simply
     * on the one list.
     */
    @Test
    void vulnerabilitySummary_countsFindingsOutsideTheAssessmentsSections() {
        String assessmentId = testAssessment.getId();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId))
                .thenReturn(Optional.of(testAssessment));

        testAssessment.setSections(new java.util.ArrayList<>());
        assertThat(assessmentService.getAssessment(assessmentId).getVulnerabilitySummary().getUnsectioned()).isZero();
        verify(vulnerabilityRepository, never()).countUnsectioned(any(), any());

        testAssessment.setSections(new java.util.ArrayList<>(java.util.List.of("Web App", "Mobile")));
        when(vulnerabilityRepository.countUnsectioned(assessmentId, testAssessment.getSections())).thenReturn(3L);
        assertThat(assessmentService.getAssessment(assessmentId).getVulnerabilitySummary().getUnsectioned()).isEqualTo(3L);
    }

    @Test
    void testGetAssessment_IncludesVulnerabilitySummary() {
        // Given
        String assessmentId = testAssessment.getId();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId))
                .thenReturn(Optional.of(testAssessment));
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.CRITICAL))
                .thenReturn(2L);
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.HIGH))
                .thenReturn(5L);
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.MEDIUM))
                .thenReturn(3L);
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.LOW))
                .thenReturn(1L);
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.INFORMATIONAL))
                .thenReturn(0L);

        // When
        AssessmentDto result = assessmentService.getAssessment(assessmentId);

        // Then
        assertThat(result.getVulnerabilitySummary()).isNotNull();
        assertThat(result.getVulnerabilitySummary().getCritical()).isEqualTo(2L);
        assertThat(result.getVulnerabilitySummary().getHigh()).isEqualTo(5L);
        assertThat(result.getVulnerabilitySummary().getMedium()).isEqualTo(3L);
        assertThat(result.getVulnerabilitySummary().getLow()).isEqualTo(1L);
        assertThat(result.getVulnerabilitySummary().getInformational()).isEqualTo(0L);
    }

    @Test
    void testGetAssessment_VulnerabilitySummaryCountsUnopenedFindings() {
        // Given - unfinalized assessment: findings exist but none have been opened.
        // The summary reflects what's been found so far, not just opened vulns.
        String assessmentId = testAssessment.getId();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId))
                .thenReturn(Optional.of(testAssessment));
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(eq(assessmentId), any(VulnerabilitySeverity.class)))
                .thenReturn(0L);
        when(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.HIGH))
                .thenReturn(4L);

        // When
        AssessmentDto result = assessmentService.getAssessment(assessmentId);

        // Then - unopened findings are counted; the opened-only count is never used
        assertThat(result.getVulnerabilitySummary()).isNotNull();
        assertThat(result.getVulnerabilitySummary().getHigh()).isEqualTo(4L);
        verify(vulnerabilityRepository, never())
                .countByAssessmentIdAndSeverityAndOpenedAtIsNotNullAndDeletedAtIsNull(anyString(), any(VulnerabilitySeverity.class));
    }

    @Test
    void searchAssessmentsAdvanced_orgScopedUserWithNoResolvableOrg_failsClosed() {
        // Org-scoped caller whose user record resolves to no org must see nothing,
        // not fall through to an unscoped (all-orgs) query.
        var auth = new UsernamePasswordAuthenticationToken("ghost", null,
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_ORG.getPermission())));
        when(accessScopeService.resolveAssessmentScope(auth)).thenReturn(
                new AccessScopeService.AssessmentScope(
                        AccessScopeService.AssessmentScopeKind.DENIED, null, null, null, null));

        var result = assessmentService.searchAssessmentsAdvanced(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, PageRequest.of(0, 20), auth);

        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
        verify(assessmentRepository, never()).searchAdvanced(any(), any());
    }

    @Test
    void searchAssessmentsAdvanced_orgScopedUser_isForcedToOwnOrg() {
        // An org-scoped caller who passes a different organizationId is still confined to their
        // memberships: the scope is applied as its own predicate, so the requested org only ever
        // narrows within it (org-B AND {org-A} matches nothing rather than widening to org-B).
        var auth = new UsernamePasswordAuthenticationToken("org-user", null,
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_ORG.getPermission())));
        when(accessScopeService.resolveAssessmentScope(auth)).thenReturn(
                new AccessScopeService.AssessmentScope(
                        AccessScopeService.AssessmentScopeKind.ORG, java.util.Set.of("org-A"), java.util.Set.of(), null, null));
        when(assessmentRepository.searchAdvanced(any(), any())).thenReturn(Page.empty());

        assessmentService.searchAssessmentsAdvanced(
                null, null, null, "org-B", null, null, null, null, null, null,
                null, null, null, null, null, PageRequest.of(0, 20), auth);

        var captor = ArgumentCaptor.forClass(AssessmentSearchCriteria.class);
        verify(assessmentRepository).searchAdvanced(captor.capture(), any());
        assertThat(captor.getValue().scopeOrgIds()).containsExactly("org-A"); // membership scope always applied
        assertThat(captor.getValue().organizationId()).isEqualTo("org-B");   // the request narrows within it
    }

    // ── Editing the completed date of an already-completed assessment ─────────────────────

    private Assessment completedAssessment(LocalDateTime completedDate) {
        return Assessment.builder()
                .id(testAssessment.getId())
                .name(testAssessment.getName())
                .applicationId(testAssessment.getApplicationId())
                .assessmentTypeId(testAssessment.getAssessmentTypeId())
                .organizationId(testAssessment.getOrganizationId())
                .reportTemplateId(testAssessment.getReportTemplateId())
                .reportTemplateVersion(testAssessment.getReportTemplateVersion())
                .status("Completed")
                .completedDate(completedDate)
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(testAssessment.getCreatedAt())
                .build();
    }

    @Test
    void updateAssessment_superAdminCanChangeCompletedDateOfCompletedAssessment() {
        LocalDateTime original = LocalDateTime.of(2026, 1, 10, 9, 0);
        LocalDateTime corrected = LocalDateTime.of(2025, 12, 1, 17, 30);
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(completedAssessment(original)));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));

        var superAdmin = new UsernamePasswordAuthenticationToken("root", null,
                List.of(new SimpleGrantedAuthority(
                        com.faction.clientportal.security.RequiresPermissionAuthorizationManager.SUPER_ADMIN)));

        // No status in the request: the date is corrected on its own.
        AssessmentDto result = assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder().completedDate(corrected).build(), "root", superAdmin);

        assertThat(result.getCompletedDate()).isEqualTo(corrected);
        assertThat(result.getStatus()).isEqualTo("Completed");
        // Correcting the date is not a fresh completion: findings are not re-opened.
        verify(vulnerabilityRepository, never()).saveAll(any());
    }

    @Test
    void updateAssessment_regularEditorCannotChangeCompletedDateOfCompletedAssessment() {
        LocalDateTime original = LocalDateTime.of(2026, 1, 10, 9, 0);
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(completedAssessment(original)));

        var editor = new UsernamePasswordAuthenticationToken("tester", null,
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_EDIT_ALL.getPermission())));

        // Re-sending the completed status alongside the date used to slip through; it must not.
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder()
                .status("Completed")
                .completedDate(LocalDateTime.of(2025, 12, 1, 17, 30))
                .build();

        assertThatThrownBy(() -> assessmentService.updateAssessment(
                testAssessment.getId(), request, "tester", editor))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(assessmentRepository, never()).save(any(Assessment.class));
    }

    @Test
    void updateAssessment_completionTransitionStillHonorsSuppliedDateFromAnyEditor() {
        // The Faction 1 importer completes historical assessments with their real completion date
        // and is not a super admin — that path must keep working.
        LocalDateTime historical = LocalDateTime.of(2024, 6, 15, 12, 0);
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(List.of());

        var editor = new UsernamePasswordAuthenticationToken("importer", null,
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_EDIT_ALL.getPermission())));

        AssessmentDto result = assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder().status("Completed").completedDate(historical).build(),
                "importer", editor);

        assertThat(result.getCompletedDate()).isEqualTo(historical);
    }

    @Test
    void testCreateAssessment_WithoutTemplateUsesTheDefaultForItsType() {
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Successor")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .build();

        when(applicationRepository.findById(testApplication.getId())).thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId())).thenReturn(Optional.of(testAssessmentType));
        when(defaultReportTemplateService.resolveForAssessmentType(testAssessmentType.getId())).thenReturn(testTemplate);
        ArgumentCaptor<Assessment> saved = ArgumentCaptor.forClass(Assessment.class);
        when(assessmentRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

        assessmentService.createAssessment(request, "testuser");

        assertThat(saved.getValue().getReportTemplateId()).isEqualTo(testTemplate.getId());
        assertThat(saved.getValue().getTemplateName()).isEqualTo(testTemplate.getName());
        verify(reportTemplateRepository, never()).findByIdAndDeletedAtIsNull(any());
    }

    // ── Per-assessment workflow ─────────────────────────────────────────────

    @Test
    void aNewAssessmentTakesItsTypesWorkflowAndThatWorkflowsNewStatus() {
        // Given as in testCreateAssessment_Success, and:
        secondWorkflowInCatalog();
        testAssessmentType.setWorkflowId(TestWorkflows.SECOND_ID);
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("New Assessment")
                .applicationId(testApplication.getId())
                .assessmentTypeId(testAssessmentType.getId())
                .reportTemplateId(testTemplate.getId())
                .assessorIds(List.of(testUser.getId()))
                .engagementManagerId(testUser.getId())
                .startDate(LocalDateTime.now())
                .plannedEndDate(LocalDateTime.now().plusDays(7))
                .scope("Assessment scope")
                .initialFieldValues(new HashMap<>())
                .build();

        when(applicationRepository.findById(testApplication.getId()))
                .thenReturn(Optional.of(testApplication));
        when(assessmentTypeRepository.findById(testAssessmentType.getId()))
                .thenReturn(Optional.of(testAssessmentType));
        when(reportTemplateRepository.findByIdAndDeletedAtIsNull(testTemplate.getId()))
                .thenReturn(Optional.of(testTemplate));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenReturn(testAssessment);

        // When: the same createAssessment call as testCreateAssessment_Success
        assessmentService.createAssessment(request, "testuser");

        // Then
        ArgumentCaptor<Assessment> saved = ArgumentCaptor.forClass(Assessment.class);
        verify(assessmentRepository, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues().get(0).getWorkflowId()).isEqualTo(TestWorkflows.SECOND_ID);
        assertThat(saved.getAllValues().get(0).getStatus()).isEqualTo("Draft");
    }

    @Test
    void completingUsesTheAssessmentsOwnCompletedStatusAndSlas() {
        AssessmentWorkflow second = secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Fieldwork");
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder().status("Signed Off").build();
        Vulnerability unopened = Vulnerability.builder().id("v-1").assessmentId(testAssessment.getId())
                .severity(com.faction.clientportal.model.VulnerabilitySeverity.HIGH).status("None").build();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId())).thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(new ArrayList<>(List.of(unopened)));
        when(assessmentChecklistRepository.findByAssessmentId(testAssessment.getId())).thenReturn(List.of());

        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        assertThat(testAssessment.getCompletedDate()).isNotNull();
        assertThat(unopened.getStatus()).isEqualTo("Open");
        verify(slaService).refreshAll(anyList(), eq(second));
        verify(applicationService).addSystemComment(eq(testApplication.getId()), contains("**Assessment completed**"), eq("testuser"));
    }

    @Test
    void anotherWorkflowsCompletedStatusDoesNotCompleteTheAssessment() {
        secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Fieldwork");
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder().status("Completed").build();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId())).thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));

        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        assertThat(testAssessment.getCompletedDate()).isNull();
        verify(applicationService, never()).addSystemComment(any(), contains("**Assessment completed**"), any());
    }

    @Test
    void theReopenWindowAppliesToTheAssessmentsOwnCompletedStatus() {
        secondWorkflowInCatalog();
        Assessment signedOff = Assessment.builder().workflowId(TestWorkflows.SECOND_ID)
                .status("Signed Off").completedDate(LocalDateTime.now().minusHours(1)).build();
        Assessment completedOnSecond = Assessment.builder().workflowId(TestWorkflows.SECOND_ID)
                .status("Completed").completedDate(LocalDateTime.now().minusHours(1)).build();

        assertThat(assessmentService.withinReopenWindow(signedOff)).isTrue();
        assertThat(assessmentService.withinReopenWindow(completedOnSecond)).isFalse();
    }

    @Test
    void thePastDueFlagIgnoresAnAssessmentCompletedInItsOwnWorkflow() {
        // Given as in testIsPastDue_Calculation (the planned end date is in the past), and:
        secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Signed Off");
        testAssessment.setPlannedEndDate(LocalDateTime.now().minusDays(1));
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));

        // Then: the same call returns isPastDue false for "Signed Off"...
        AssessmentDto dto = assessmentService.getAssessment(testAssessment.getId());
        assertThat(dto.getIsPastDue()).isFalse();

        // ...and, repeating it with testAssessment.setStatus("Completed"), isPastDue true:
        testAssessment.setStatus("Completed");
        dto = assessmentService.getAssessment(testAssessment.getId());
        assertThat(dto.getIsPastDue()).isTrue();
    }

    @Test
    void theDateWindowMovesAnAssessmentToItsOwnWorkflowsInProgressStatus() {
        secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Draft");
        testAssessment.setStartDate(LocalDateTime.now().minusDays(1));
        testAssessment.setPlannedEndDate(LocalDateTime.now().plusDays(5));
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        assessmentService.getAssessment(testAssessment.getId(), null);

        assertThat(testAssessment.getStatus()).isEqualTo("Fieldwork");
    }

    @Test
    void reopeningASignedOffAssessmentOutsideTheWindowIsRefused() {
        secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Signed Off");
        testAssessment.setCompletedDate(LocalDateTime.now().minusYears(5));
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder().status("Fieldwork").build();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId())).thenReturn(Optional.of(testAssessment));

        assertThatThrownBy(() -> assessmentService.updateAssessment(testAssessment.getId(), request, "testuser"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("can no longer be reopened");
    }

    @Test
    void anotherWorkflowsCompletedStatusIsNotAReopen() {
        secondWorkflowInCatalog();
        testAssessment.setWorkflowId(TestWorkflows.SECOND_ID);
        testAssessment.setStatus("Completed");  // not completed on the second workflow
        testAssessment.setCompletedDate(LocalDateTime.now().minusYears(5));
        UpdateAssessmentRequest request = UpdateAssessmentRequest.builder().status("Fieldwork").build();
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId())).thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));

        assessmentService.updateAssessment(testAssessment.getId(), request, "testuser");

        assertThat(testAssessment.getStatus()).isEqualTo("Fieldwork");
    }

    @Test
    void searchAssessmentsAdvanced_bindsEveryWorkflowsCompletedStatusFromOneCatalogLoad() {
        secondWorkflowInCatalog();
        var auth = new UsernamePasswordAuthenticationToken("org-user", null,
                List.of(new SimpleGrantedAuthority(Permission.ASSESSMENTS_READ_ORG.getPermission())));
        when(accessScopeService.resolveAssessmentScope(auth)).thenReturn(
                new AccessScopeService.AssessmentScope(
                        AccessScopeService.AssessmentScopeKind.ORG, java.util.Set.of("org-A"), java.util.Set.of(), null, null));
        when(assessmentRepository.searchAdvanced(any(), any())).thenReturn(Page.empty());

        assessmentService.searchAssessmentsAdvanced(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, PageRequest.of(0, 20), auth);

        var captor = ArgumentCaptor.forClass(AssessmentSearchCriteria.class);
        verify(assessmentRepository).searchAdvanced(captor.capture(), any());
        CompletedStatusFilter completed = captor.getValue().completed();
        assertThat(completed.workflowIds()).containsExactly("default", TestWorkflows.SECOND_ID);
        assertThat(completed.completedStatuses()).containsExactly("Completed", "Signed Off");
        assertThat(completed.knownWorkflowIds()).containsExactly("default", TestWorkflows.SECOND_ID);
        assertThat(completed.defaultWorkflowId()).isEqualTo("default");
        verify(workflowCatalogService, times(1)).load();
    }

    @Test
    void getMetrics_pastDueUsesEachAssessmentsOwnWorkflowsCompletedStatus() {
        secondWorkflowInCatalog();
        Assessment secondDone = lateAssessment("m-second-done", TestWorkflows.SECOND_ID, "Signed Off");
        Assessment secondDoneToo = lateAssessment("m-second-done-too", TestWorkflows.SECOND_ID, "Signed Off");
        Assessment secondCompleted = lateAssessment("m-second-completed", TestWorkflows.SECOND_ID, "Completed");
        Assessment defaultDone = lateAssessment("m-default-done", "default", "Completed");
        Assessment unknownDone = lateAssessment("m-unknown-done", "gone-workflow", "Completed");
        List<Assessment> all = List.of(secondDone, secondDoneToo, secondCompleted, defaultDone, unknownDone);
        when(assessmentRepository.findAll()).thenReturn(all);
        when(assessmentRepository.findPastDue(any(LocalDateTime.class))).thenReturn(all);

        AssessmentMetricsDto metrics = assessmentService.getMetrics(null);

        // Only the second-workflow assessment sitting in Default Workflow's completed status is still open
        // (the Default-only check counted the two "Signed Off" ones instead).
        assertThat(metrics.getPastDueCount()).isEqualTo(1L);
        verify(workflowCatalogService, times(1)).load();
    }

    @Test
    void updateAssessment_moveToTypeWorkflowLoadsTheCatalogOnlyOnce() {
        AssessmentWorkflow second = secondWorkflowInCatalog();
        testAssessment.setWorkflowId("default");
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.findById(testAssessment.getId())).thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(assessmentTypeRepository.findById(testAssessmentType.getId())).thenReturn(Optional.of(
                AssessmentType.builder().id(testAssessmentType.getId()).name(testAssessmentType.getName())
                        .workflowId(second.getId()).createdAt(LocalDateTime.now()).build()));

        var superAdmin = new UsernamePasswordAuthenticationToken("root", null,
                List.of(new SimpleGrantedAuthority(
                        com.faction.clientportal.security.RequiresPermissionAuthorizationManager.SUPER_ADMIN)));

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder().moveToTypeWorkflow(true).build(), "root", superAdmin);

        // One catalog load for the whole request: the pre-save validation (checkMove) and the
        // post-save move both take the same already-loaded catalog rather than loading their own.
        verify(workflowCatalogService, times(1)).load();
        verify(workflowMoveService).checkMove(eq(testAssessment), eq(second.getId()), any());
        verify(workflowMoveService).move(eq(testAssessment.getId()), eq(second.getId()), eq(false), any());
    }

    private static Assessment lateAssessment(String id, String workflowId, String status) {
        return Assessment.builder()
                .id(id)
                .workflowId(workflowId)
                .status(status)
                .plannedEndDate(LocalDateTime.now().minusDays(1))
                .fieldDefinitions(new ArrayList<>())
                .fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now())
                .build();
    }

    // ── which saves are worth an email ───────────────────────────────────────

    private void stubUpdate() {
        when(assessmentRepository.findByIdAndDeletedAtIsNull(testAssessment.getId()))
                .thenReturn(Optional.of(testAssessment));
        when(assessmentRepository.save(any(Assessment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private com.faction.clientportal.model.EmailNotificationEvent emailedEvent() {
        ArgumentCaptor<com.faction.clientportal.service.email.EventNotificationEmailSender.Event> captor =
                ArgumentCaptor.forClass(
                        com.faction.clientportal.service.email.EventNotificationEmailSender.Event.class);
        verify(eventEmailSender).send(captor.capture());
        return captor.getValue().getEvent();
    }

    /**
     * The assessment screen saves as you type, so a stakeholder list was getting an "Assessment
     * changed" email for every edit to a custom field — and for every keystroke's worth of autosave
     * behind it. Nothing in that mail told the reader what changed, because nothing they care about
     * had.
     */
    @Test
    void updateAssessment_fieldValueEditSendsNoEmail() {
        com.faction.clientportal.model.UserDefinedField summary =
                com.faction.clientportal.model.UserDefinedField.builder()
                        .id("f-1").variableName("summary1").displayName("Executive Summary")
                        .fieldType(com.faction.clientportal.model.FieldType.RICH_TEXT)
                        .build();
        testAssessment.getFieldDefinitions().add(summary);
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .fieldValues(java.util.Map.of("f-1", "Rewritten summary"))
                        .build(),
                "testuser");

        verify(eventEmailSender, never()).send(any());
    }

    @Test
    void updateAssessment_renamingOrRescopingSendsNoEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .name("Renamed assessment")
                        .scope("A wider scope")
                        .build(),
                "testuser");

        verify(eventEmailSender, never()).send(any());
    }

    /** Assessor changes are announced to the person assigned, not to the whole stakeholder list. */
    @Test
    void updateAssessment_assessorChangeSendsNoEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .assessorIds(List.of("user-2"))
                        .build(),
                "testuser");

        verify(eventEmailSender, never()).send(any());
    }

    @Test
    void updateAssessment_statusChangeSendsTheChangedEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder().status("Testing").build(),
                "testuser");

        assertThat(emailedEvent())
                .isEqualTo(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_CHANGED);
    }

    @Test
    void updateAssessment_startDateChangeSendsTheChangedEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .startDate(testAssessment.getStartDate().plusDays(3))
                        .build(),
                "testuser");

        assertThat(emailedEvent())
                .isEqualTo(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_CHANGED);
    }

    @Test
    void updateAssessment_plannedEndDateChangeSendsTheChangedEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .plannedEndDate(testAssessment.getPlannedEndDate().plusDays(7))
                        .build(),
                "testuser");

        assertThat(emailedEvent())
                .isEqualTo(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_CHANGED);
    }

    /** Re-saving the same dates is not a date change. */
    @Test
    void updateAssessment_resendingTheSameDatesSendsNoEmail() {
        stubUpdate();

        assessmentService.updateAssessment(testAssessment.getId(),
                UpdateAssessmentRequest.builder()
                        .startDate(testAssessment.getStartDate())
                        .plannedEndDate(testAssessment.getPlannedEndDate())
                        .build(),
                "testuser");

        verify(eventEmailSender, never()).send(any());
    }

    // ── announceNewAssessment ─────────────────────────────────────────────────

    @Test
    void announceNewAssessment_withoutNotify_onlyFiresTheExtensionEvent() {
        Assessment assessment = Assessment.builder()
                .id("a-1").name("Quiet").assessorIds(List.of("u-1"))
                .engagementManagerId("u-2").build();

        assessmentService.announceNewAssessment(assessment, false);

        verify(extensionEventService).assessmentChanged(
                "a-1", com.faction.extender.AssessmentManager.Operation.Create);
        verifyNoInteractions(eventEmailSender);
        verify(userRepository, never()).findById(any());
    }

    @Test
    void announceNewAssessment_withNotify_notifiesAndEmails() {
        Assessment assessment = Assessment.builder()
                .id("a-2").name("Loud").assessorIds(List.of("u-1")).build();
        when(userRepository.findById("u-1")).thenReturn(Optional.of(
                User.builder().id("u-1").username("jane").build()));

        assessmentService.announceNewAssessment(assessment, true);

        verify(userRepository).findById("u-1");
        verify(eventEmailSender).send(any());
        verify(extensionEventService).assessmentChanged(
                "a-2", com.faction.extender.AssessmentManager.Operation.Create);
    }
}
