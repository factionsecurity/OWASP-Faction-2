package com.faction.clientportal.controller.v1;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.InlineImage;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.Team;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.InlineImageRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RoleAssumptionLogRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.TeamRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.security.JwtTokenProvider;
import com.faction.clientportal.security.MediaAccessCookie;
import com.faction.clientportal.service.JwtService;
import com.faction.clientportal.service.StorageService;
import com.faction.clientportal.util.StoredObjects;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A super admin viewing the app as another role: who may do it, what the assumed token carries,
 * what the client view shows, and what is remembered and logged.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AssumeRoleControllerTest extends TestContainersConfig {

    private static final List<String> PENTESTER_PERMS = List.of(
            Permission.ASSESSMENTS_READ_ALL.getPermission(),
            Permission.VULNERABILITIES_READ_ALL.getPermission());
    private static final List<String> CLIENT_PERMS = List.of(
            Permission.VULNERABILITIES_READ_ORG.getPermission(),
            Permission.ASSESSMENTS_READ_ORG.getPermission(),
            Permission.APPLICATIONS_READ_ORG.getPermission());

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtService jwtService;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private SubOrganizationRepository subOrganizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentTypeRepository assessmentTypeRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private InlineImageRepository inlineImageRepository;
    @Autowired private RoleAssumptionLogRepository roleAssumptionLogRepository;
    @Autowired private TeamRepository teamRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockBean private StorageService storageService;

    @Value("${jwt.secret}") private String jwtSecret;

    private User admin;
    private String adminToken;
    private String managerToken;
    private Role pentester;
    private Role auditor;
    private Role clientRead;
    private Role secondAdmin;
    private Organization orgA;
    private Organization orgB;
    private SubOrganization subA1;
    private SubOrganization subB1;
    private Application appA1;
    private String typeId;

    @BeforeEach
    void setUp() {
        roleAssumptionLogRepository.deleteAll();
        inlineImageRepository.deleteAll();
        vulnerabilityRepository.deleteAll();
        assessmentRepository.deleteAll();
        assessmentTypeRepository.deleteAll();
        applicationRepository.deleteAll();
        subOrganizationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        teamRepository.deleteAll();

        when(storageService.openStream(anyString()))
                .thenReturn(StoredObjects.of("png".getBytes(StandardCharsets.UTF_8), "image/png"));

        Role superAdmin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(List.of("super_admin")).build());
        Role managerRole = roleRepository.save(Role.builder().name("Manager")
                .permissions(List.of(Permission.ASSESSMENTS_READ_ALL.getPermission())).build());
        pentester = roleRepository.save(Role.builder().name("Pentester").description("Tests things")
                .permissions(PENTESTER_PERMS).build());
        auditor = roleRepository.save(Role.builder().name("Auditor")
                .permissions(List.of(Permission.ASSESSMENTS_READ_ALL.getPermission())).build());
        clientRead = roleRepository.save(Role.builder().name("Client Read")
                .permissions(CLIENT_PERMS).externalRole(true).build());
        secondAdmin = roleRepository.save(Role.builder().name("Second Admin")
                .permissions(List.of("super_admin", Permission.ASSESSMENTS_READ_ALL.getPermission())).build());

        admin = saveUser("admin", superAdmin);
        saveUser("manager", managerRole);
        adminToken = token("admin", List.of("super_admin"));
        managerToken = token("manager", managerRole.getPermissions());

        typeId = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Pentest").createdAt(LocalDateTime.now()).build()).getId();

        orgA = organizationRepository.save(Organization.builder().name("A").description("d").build());
        orgB = organizationRepository.save(Organization.builder().name("B").description("d").build());
        subA1 = subOrganizationRepository.save(SubOrganization.builder()
                .organizationId(orgA.getId()).name("A1").createdAt(LocalDateTime.now()).build());
        subB1 = subOrganizationRepository.save(SubOrganization.builder()
                .organizationId(orgB.getId()).name("B1").createdAt(LocalDateTime.now()).build());

        populate(orgA, "A");
        populate(orgB, "B");
        appA1 = applicationRepository.save(Application.builder().name("appA1")
                .organizationId(orgA.getId()).subOrganizationId(subA1.getId())
                .createdAt(LocalDateTime.now()).build());
    }

    // ── who may assume ──────────────────────────────────────────────────────────

    @Test
    void nonSuperAdminCannotAssume() throws Exception {
        assume(managerToken, pentester.getId(), null, null).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/auth/assume-role/options")
                        .header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/auth/assume-role/resume")
                        .header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isForbidden());
        assertThat(roleAssumptionLogRepository.count()).isZero();
    }

    @Test
    void unauthenticatedCallIsRefused() throws Exception {
        int status = mockMvc.perform(post("/api/v1/auth/assume-role")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(pentester.getId(), null, null)))
                .andReturn().getResponse().getStatus();
        assertThat(status).isIn(401, 403);
        status = mockMvc.perform(get("/api/v1/auth/assume-role/options")).andReturn().getResponse().getStatus();
        assertThat(status).isIn(401, 403);
    }

    @Test
    void assumedTokenCannotAssumeAgain() throws Exception {
        String assumed = assumedToken(pentester.getId(), null, null);

        assume(assumed, auditor.getId(), null, null).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/auth/assume-role/options")
                        .header("Authorization", "Bearer " + assumed))
                .andExpect(status().isForbidden());
    }

    // ── what the token carries ──────────────────────────────────────────────────

    @Test
    void internalRoleTokenHasExactlyRolePermissions() throws Exception {
        String json = assume(adminToken, pentester.getId(), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.isInternal").value(true))
                .andExpect(jsonPath("$.assumed.roleId").value(pentester.getId()))
                .andExpect(jsonPath("$.assumed.roleName").value("Pentester"))
                .andExpect(jsonPath("$.assumed.organizationId").doesNotExist())
                .andExpect(jsonPath("$.assumed.readOnly").value(false))
                .andReturn().getResponse().getContentAsString();

        List<String> authorities = JsonPath.read(json, "$.authorities");
        assertThat(authorities).containsExactlyInAnyOrderElementsOf(PENTESTER_PERMS);
        String token = JsonPath.read(json, "$.token");
        assertThat(jwtTokenProvider.getAuthorities(token))
                .containsExactlyInAnyOrderElementsOf(PENTESTER_PERMS)
                .doesNotContain("super_admin");
        assertThat(jwtTokenProvider.getUsername(token)).isEqualTo("admin");
        assertThat(jwtTokenProvider.getAssumedRole(token)).hasValueSatisfying(r -> {
            assertThat(r.roleId()).isEqualTo(pentester.getId());
            assertThat(r.organizationId()).isNull();
        });
    }

    @Test
    void roleContainingSuperAdminIsRejectedAndNotListed() throws Exception {
        assume(adminToken, secondAdmin.getId(), null, null).andExpect(status().isBadRequest());

        List<String> roleNames = JsonPath.read(options(adminToken), "$.roles[*].name");
        assertThat(roleNames)
                .doesNotContain("Second Admin", "Super Admin")
                .containsExactly("Auditor", "Client Read", "Manager", "Pentester");
    }

    @Test
    void unknownRoleIsRejected() throws Exception {
        assume(adminToken, "no-such-role", null, null).andExpect(status().isBadRequest());
        assume(adminToken, "", null, null).andExpect(status().isBadRequest());
    }

    @Test
    void externalRoleRequiresOrganization() throws Exception {
        assume(adminToken, clientRead.getId(), null, null).andExpect(status().isBadRequest());
        assume(adminToken, clientRead.getId(), null, subA1.getId()).andExpect(status().isBadRequest());
        assume(adminToken, clientRead.getId(), "no-such-org", null).andExpect(status().isBadRequest());
        assertThat(roleAssumptionLogRepository.count()).isZero();
    }

    @Test
    void internalRoleRejectsOrganization() throws Exception {
        assume(adminToken, pentester.getId(), orgA.getId(), null).andExpect(status().isBadRequest());
        assume(adminToken, pentester.getId(), null, subA1.getId()).andExpect(status().isBadRequest());
    }

    @Test
    void subOrganizationMustBelongToOrganization() throws Exception {
        assume(adminToken, clientRead.getId(), orgA.getId(), subB1.getId()).andExpect(status().isBadRequest());
        assume(adminToken, clientRead.getId(), orgA.getId(), "no-such-sub").andExpect(status().isBadRequest());
    }

    // ── what the client view shows ──────────────────────────────────────────────

    @Test
    void clientViewShowsOnlyThatOrganization() throws Exception {
        String json = assume(adminToken, clientRead.getId(), orgA.getId(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isInternal").value(false))
                .andExpect(jsonPath("$.assumed.readOnly").value(true))
                .andExpect(jsonPath("$.assumed.organizationId").value(orgA.getId()))
                .andExpect(jsonPath("$.assumed.organizationName").value("A"))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(json, "$.token");

        for (String path : List.of("/api/v1/applications", "/api/v1/assessments", "/api/v1/vulnerabilities")) {
            List<String> orgIds = listOrgIds(path, token);
            assertThat(orgIds).as(path).isNotEmpty().containsOnly(orgA.getId());
        }
    }

    @Test
    void subOrganizationViewShowsOnlyItsApplications() throws Exception {
        String token = assumedToken(clientRead.getId(), orgA.getId(), subA1.getId());

        String json = list("/api/v1/applications", token);
        List<String> ids = JsonPath.read(json, "$.data[*].id");
        assertThat(ids).containsExactly(appA1.getId());
    }

    @Test
    void adminRowIsUnchangedByAssumedRequests() throws Exception {
        String token = assumedToken(clientRead.getId(), orgA.getId(), null);
        for (String path : List.of("/api/v1/applications", "/api/v1/assessments", "/api/v1/vulnerabilities")) {
            list(path, token);
        }
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        User reloaded = userRepository.findById(admin.getId()).orElseThrow();
        assertThat(reloaded.getIsInternal()).isTrue();
        assertThat(reloaded.getOrganizationIds()).isEmpty();
        assertThat(reloaded.getSubOrganizationIds()).isEmpty();
        assertThat(reloaded.getRoleIds()).containsExactlyElementsOf(admin.getRoleIds());
    }

    // ── the admin's own teams and assignments ───────────────────────────────────

    @Test
    void clientViewIgnoresTheAdminsTeamsAndAssignments() throws Exception {
        AdminsOwnWork work = adminsOwnWorkInOrgB();
        Role teamClient = roleRepository.save(Role.builder().name("Team Client").externalRole(true)
                .permissions(List.of(
                        Permission.ASSESSMENTS_READ_TEAM.getPermission(),
                        Permission.VULNERABILITIES_READ_TEAM.getPermission(),
                        Permission.USERS_READ_TEAM.getPermission(),
                        Permission.ASSESSMENTS_READ_ASSIGNED.getPermission()))
                .build());

        String token = assumedToken(teamClient.getId(), orgA.getId(), null);

        // A real member of A in this role has no teams and no assessor assignments: they see none
        // of it, and neither may the admin viewing as them.
        String assessments = list("/api/v1/assessments", token);
        assertThat(JsonPath.<List<String>>read(assessments, "$.data[*].id"))
                .doesNotContain(work.teamAssessmentId(), work.assignedAssessmentId());
        assertThat(JsonPath.<List<String>>read(assessments, "$.data[*].organizationId"))
                .doesNotContain(orgB.getId());

        String vulnerabilities = list("/api/v1/vulnerabilities", token);
        assertThat(JsonPath.<List<String>>read(vulnerabilities, "$.data[*].name"))
                .doesNotContain("Team finding", "Assigned finding");
        assertThat(JsonPath.<List<String>>read(vulnerabilities, "$.data[*].organizationId"))
                .doesNotContain(orgB.getId());

        String users = list("/api/v1/users", token);
        assertThat(JsonPath.<List<String>>read(users, "$.data[*].username")).doesNotContain("teammate");
    }

    @Test
    void clientViewWithTheAssignedTierShowsNoneOfTheAdminsAssignments() throws Exception {
        AdminsOwnWork work = adminsOwnWorkInOrgB();
        Role assignedClient = roleRepository.save(Role.builder().name("Assigned Client").externalRole(true)
                .permissions(List.of(
                        Permission.ASSESSMENTS_READ_ASSIGNED.getPermission(),
                        Permission.VULNERABILITIES_READ_ASSESSMENT.getPermission()))
                .build());

        String token = assumedToken(assignedClient.getId(), orgA.getId(), null);

        assertThat(JsonPath.<List<String>>read(list("/api/v1/assessments", token), "$.data[*].id"))
                .doesNotContain(work.assignedAssessmentId());
        mockMvc.perform(get("/api/v1/assessments/{id}", work.assignedAssessmentId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(403, 404));
        // vulnerabilities:read:assessment borrows the assessment scope, so the findings go too.
        mockMvc.perform(get("/api/v1/assessments/{id}/vulnerabilities", work.assignedAssessmentId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(403, 404));
    }

    @Test
    void internalViewKeepsTheAdminsTeamAndAssignments() throws Exception {
        AdminsOwnWork work = adminsOwnWorkInOrgB();
        Role teamTester = roleRepository.save(Role.builder().name("Team Tester")
                .permissions(List.of(
                        Permission.ASSESSMENTS_READ_TEAM.getPermission(),
                        Permission.VULNERABILITIES_READ_TEAM.getPermission(),
                        Permission.USERS_READ_TEAM.getPermission()))
                .build());
        Role assignedTester = roleRepository.save(Role.builder().name("Assigned Tester")
                .permissions(List.of(Permission.ASSESSMENTS_READ_ASSIGNED.getPermission()))
                .build());

        String token = assumedToken(teamTester.getId(), null, null);
        assertThat(JsonPath.<List<String>>read(list("/api/v1/assessments", token), "$.data[*].id"))
                .contains(work.teamAssessmentId());
        assertThat(JsonPath.<List<String>>read(list("/api/v1/vulnerabilities", token), "$.data[*].name"))
                .contains("Team finding");
        assertThat(JsonPath.<List<String>>read(list("/api/v1/users", token), "$.data[*].username"))
                .contains("teammate");

        String assigned = assumedToken(assignedTester.getId(), null, null);
        assertThat(JsonPath.<List<String>>read(list("/api/v1/assessments", assigned), "$.data[*].id"))
                .contains(work.assignedAssessmentId());
    }

    @Test
    void globalSearchIsRefusedInAClientView() throws Exception {
        String token = assumedToken(clientRead.getId(), orgA.getId(), null);
        mockMvc.perform(get("/api/v1/search").param("q", "Assessment")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void assumingWorksAfterSigningInWithDifferentCase() throws Exception {
        // Usernames are case-insensitive at sign-in; the token carries the stored name, which is
        // what the assumed token, /auth/me and the effective-user lookup key on.
        User row = userRepository.findById(admin.getId()).orElseThrow();
        row.setPassword(passwordEncoder.encode("secret-pass"));
        userRepository.save(row);

        String json = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ADMIN\",\"password\":\"secret-pass\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(json, "$.token");
        assertThat(jwtTokenProvider.getUsername(token)).isEqualTo("admin");

        String assumed = JsonPath.read(assume(token, clientRead.getId(), orgA.getId(), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + assumed))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.isInternal").value(false));
        mockMvc.perform(post("/api/v1/auth/assume-role/resume").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    // ── /auth/me ────────────────────────────────────────────────────────────────

    @Test
    void meReportsAssumption() throws Exception {
        String token = assumedToken(clientRead.getId(), orgA.getId(), subA1.getId());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.isInternal").value(false))
                .andExpect(jsonPath("$.roles").value(org.hamcrest.Matchers.contains("Client Read")))
                .andExpect(jsonPath("$.assumed.roleId").value(clientRead.getId()))
                .andExpect(jsonPath("$.assumed.roleName").value("Client Read"))
                .andExpect(jsonPath("$.assumed.organizationName").value("A"))
                .andExpect(jsonPath("$.assumed.subOrganizationName").value("A1"))
                .andExpect(jsonPath("$.assumed.readOnly").value(true));

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isInternal").value(true))
                .andExpect(jsonPath("$.roles").value(org.hamcrest.Matchers.contains("Super Admin")))
                .andExpect(jsonPath("$.assumed").doesNotExist());
    }

    @Test
    void meSurvivesDeletedOrganization() throws Exception {
        String token = assumedToken(clientRead.getId(), orgA.getId(), null);

        organizationRepository.deleteById(orgA.getId());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isInternal").value(false))
                .andExpect(jsonPath("$.assumed.roleName").value("Client Read"))
                .andExpect(jsonPath("$.assumed.organizationId").value(orgA.getId()))
                .andExpect(jsonPath("$.assumed.organizationName").doesNotExist());
        for (String path : List.of("/api/v1/applications", "/api/v1/assessments", "/api/v1/vulnerabilities")) {
            assertThat(listOrgIds(path, token)).as(path).isEmpty();
        }
    }

    @Test
    void meSurvivesDeletedRole() throws Exception {
        String token = assumedToken(pentester.getId(), null, null);

        roleRepository.deleteById(pentester.getId());

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles").isEmpty())
                .andExpect(jsonPath("$.assumed.roleId").value(pentester.getId()))
                .andExpect(jsonPath("$.assumed.roleName").doesNotExist());
    }

    // ── recent and log ──────────────────────────────────────────────────────────

    @Test
    void recentKeepsThreeNewestFirstAndDropsDeleted() throws Exception {
        assumedToken(pentester.getId(), null, null);
        assumedToken(auditor.getId(), null, null);
        assumedToken(clientRead.getId(), orgA.getId(), subA1.getId());
        assumedToken(clientRead.getId(), orgB.getId(), null);

        String json = options(adminToken);
        List<String> roleIds = JsonPath.read(json, "$.recent[*].roleId");
        assertThat(roleIds).containsExactly(clientRead.getId(), clientRead.getId(), auditor.getId());
        assertThat(JsonPath.<String>read(json, "$.recent[0].organizationName")).isEqualTo("B");
        assertThat(JsonPath.<Boolean>read(json, "$.recent[0].readOnly")).isTrue();
        assertThat(JsonPath.<String>read(json, "$.recent[1].organizationName")).isEqualTo("A");
        assertThat(JsonPath.<String>read(json, "$.recent[1].subOrganizationName")).isEqualTo("A1");
        assertThat(JsonPath.<String>read(json, "$.recent[2].roleName")).isEqualTo("Auditor");

        roleRepository.deleteById(auditor.getId());
        subOrganizationRepository.deleteById(subA1.getId());

        List<String> remaining = JsonPath.read(options(adminToken), "$.recent[*].organizationName");
        assertThat(remaining).containsExactly("B");
    }

    @Test
    void recentIsEmptyForAnAdminWithNoneStored() throws Exception {
        // Rows that predate the column hold NULL.
        User row = userRepository.findById(admin.getId()).orElseThrow();
        row.setRecentAssumedRoles(null);
        userRepository.save(row);

        mockMvc.perform(get("/api/v1/auth/assume-role/options").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recent").isEmpty())
                .andExpect(jsonPath("$.roles[0].id").value(auditor.getId()))
                .andExpect(jsonPath("$.roles[0].externalRole").value(false))
                .andExpect(jsonPath("$.roles[1].externalRole").value(true));
        assumedToken(pentester.getId(), null, null);
        assertThat(userRepository.findById(admin.getId()).orElseThrow().getRecentAssumedRoles()).hasSize(1);
    }

    @Test
    void assumeAndResumeAreLogged() throws Exception {
        assumedToken(clientRead.getId(), orgA.getId(), subA1.getId());
        mockMvc.perform(post("/api/v1/auth/assume-role/resume").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Resumed."));

        mockMvc.perform(get("/api/v1/admin/logs/role-assumptions").param("page", "0").param("size", "10")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(2))
                .andExpect(jsonPath("$.data[0].action").value("RESUME"))
                .andExpect(jsonPath("$.data[0].username").value("admin"))
                .andExpect(jsonPath("$.data[1].action").value("ASSUME"))
                .andExpect(jsonPath("$.data[1].userId").value(admin.getId()))
                .andExpect(jsonPath("$.data[1].roleId").value(clientRead.getId()))
                .andExpect(jsonPath("$.data[1].roleName").value("Client Read"))
                .andExpect(jsonPath("$.data[1].organizationName").value("A"))
                .andExpect(jsonPath("$.data[1].subOrganizationName").value("A1"))
                .andExpect(jsonPath("$.data[1].createdAt").isNotEmpty());

        mockMvc.perform(get("/api/v1/admin/logs/role-assumptions")
                        .header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isForbidden());
    }

    // ── token lifetime and media cookie ─────────────────────────────────────────

    @Test
    void assumedTokenExpiresNoLaterThanOriginal() throws Exception {
        // An original token with less life left than a fresh one would get.
        Date originalExpiry = new Date(System.currentTimeMillis() + 120_000);
        String original = Jwts.builder()
                .subject("admin")
                .claim("authorities", List.of("super_admin"))
                .issuedAt(new Date())
                .expiration(originalExpiry)
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();

        String json = assume(original, pentester.getId(), null, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String assumed = JsonPath.read(json, "$.token");

        assertThat(jwtTokenProvider.getExpiration(assumed))
                .isBeforeOrEqualTo(jwtTokenProvider.getExpiration(original));
    }

    @Test
    void mediaCookieFollowsTheView() throws Exception {
        MockHttpServletResponse assumed = assume(adminToken, clientRead.getId(), orgA.getId(), null)
                .andExpect(status().isOk()).andReturn().getResponse();
        String assumedCookie = mediaCookie(assumed);
        assertThat(assumedCookie).isEqualTo(JsonPath.read(assumed.getContentAsString(), "$.token"));
        // The JWT filter tops up a missing cookie with the presented token; that one must not survive.
        assertThat(assumed.getHeaders(HttpHeaders.SET_COOKIE)).hasSize(1);

        image("img-A", assumedCookie).andExpect(status().isOk());
        image("img-B", assumedCookie).andExpect(status().isForbidden());

        MockHttpServletResponse resumed = mockMvc.perform(post("/api/v1/auth/assume-role/resume")
                        .header("Authorization", "Bearer " + adminToken)
                        .cookie(new Cookie(MediaAccessCookie.NAME, assumedCookie)))
                .andExpect(status().isOk()).andReturn().getResponse();
        String resumedCookie = mediaCookie(resumed);
        assertThat(resumedCookie).isEqualTo(adminToken);

        image("img-B", resumedCookie).andExpect(status().isOk());
    }

    // ── helpers ─────────────────────────────────────────────────────────────────

    private ResultActions assume(String token, String roleId, String orgId, String subOrgId) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/assume-role")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(roleId, orgId, subOrgId)));
    }

    private String body(String roleId, String orgId, String subOrgId) throws Exception {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("roleId", roleId);
        body.put("organizationId", orgId);
        body.put("subOrganizationId", subOrgId);
        return objectMapper.writeValueAsString(body);
    }

    private String assumedToken(String roleId, String orgId, String subOrgId) throws Exception {
        String json = assume(adminToken, roleId, orgId, subOrgId)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.token");
    }

    private String options(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/auth/assume-role/options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String list(String path, String token) throws Exception {
        return mockMvc.perform(get(path).param("size", "50").param("showCompleted", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private List<String> listOrgIds(String path, String token) throws Exception {
        return JsonPath.read(list(path, token), "$.data[*].organizationId");
    }

    private ResultActions image(String imageId, String cookie) throws Exception {
        return mockMvc.perform(get("/api/v1/inline-images/{id}", imageId)
                .cookie(new Cookie(MediaAccessCookie.NAME, cookie)));
    }

    /** The media cookie a browser would keep from {@code response}: the last one set wins. */
    private static String mediaCookie(MockHttpServletResponse response) {
        String value = null;
        for (String header : response.getHeaders(HttpHeaders.SET_COOKIE)) {
            if (header.startsWith(MediaAccessCookie.NAME + "=")) {
                value = header.substring(MediaAccessCookie.NAME.length() + 1, header.indexOf(';'));
            }
        }
        assertThat(value).as("media cookie set").isNotNull();
        return value;
    }

    private String token(String username, List<String> authorities) {
        return jwtService.generateToken(username, authorities.stream().map(SimpleGrantedAuthority::new).toList());
    }

    private User saveUser(String username, Role role) {
        return userRepository.save(User.builder()
                .username(username).firstName(username).lastName("User")
                .email(username + "@test.com").password("x")
                .loginOption(LoginOption.NATIVE).isInternal(true)
                .roleIds(new ArrayList<>(List.of(role.getId())))
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
    }

    private record AdminsOwnWork(String teamAssessmentId, String assignedAssessmentId) {}

    /**
     * Work in organization B that reaches the admin only through their own account: an assessment
     * of a team they are on (with a teammate on the same team), and one they are an assessor on.
     */
    private AdminsOwnWork adminsOwnWorkInOrgB() {
        Team team = teamRepository.save(Team.builder().name("Red Team").createdAt(LocalDateTime.now()).build());
        User row = userRepository.findById(admin.getId()).orElseThrow();
        row.setTeamIds(new ArrayList<>(List.of(team.getId())));
        userRepository.save(row);
        User teammate = saveUser("teammate", pentester);
        teammate.setTeamIds(new ArrayList<>(List.of(team.getId())));
        userRepository.save(teammate);

        Application app = applicationRepository.save(Application.builder()
                .name("appB-own").organizationId(orgB.getId()).createdAt(LocalDateTime.now()).build());
        Assessment teamAssessment = assessmentRepository.save(Assessment.builder()
                .name("Team assessment").applicationId(app.getId()).organizationId(orgB.getId())
                .assessmentTypeId(typeId).status("Testing").teamId(team.getId())
                .fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now()).build());
        Assessment assignedAssessment = assessmentRepository.save(Assessment.builder()
                .name("Assigned assessment").applicationId(app.getId()).organizationId(orgB.getId())
                .assessmentTypeId(typeId).status("Testing")
                .assessorId(admin.getId()).assessorIds(new ArrayList<>(List.of(admin.getId())))
                .fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now()).build());
        saveVulnerability(teamAssessment, "Team finding");
        saveVulnerability(assignedAssessment, "Assigned finding");
        return new AdminsOwnWork(teamAssessment.getId(), assignedAssessment.getId());
    }

    private void saveVulnerability(Assessment assessment, String name) {
        vulnerabilityRepository.save(Vulnerability.builder()
                .name(name).severity(VulnerabilitySeverity.HIGH)
                .assessmentId(assessment.getId()).order(0)
                .status("Open").openedAt(LocalDateTime.now())
                .createdBy("system").lastUpdatedBy("system")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build());
    }

    /** An application, an assessment, a vulnerability and an inline image {@code img-<label>} in {@code org}. */
    private void populate(Organization org, String label) {
        Application app = applicationRepository.save(Application.builder()
                .name("app" + label).organizationId(org.getId()).createdAt(LocalDateTime.now()).build());
        Assessment assessment = assessmentRepository.save(Assessment.builder()
                .name("Assessment " + label).applicationId(app.getId()).organizationId(org.getId())
                .assessmentTypeId(typeId).status("Testing")
                .fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>())
                .createdAt(LocalDateTime.now()).build());
        vulnerabilityRepository.save(Vulnerability.builder()
                .name("XSS " + label).severity(VulnerabilitySeverity.HIGH)
                .assessmentId(assessment.getId()).order(0)
                .status("Open").openedAt(LocalDateTime.now())
                .createdBy("system").lastUpdatedBy("system")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build());
        inlineImageRepository.save(InlineImage.builder()
                .id("img-" + label)
                .assessmentId(assessment.getId())
                .storageKey("inline-images/" + assessment.getId() + "/img-" + label + "/shot.png")
                .originalFileName("shot.png").contentType("image/png").fileSize(3L)
                .uploadedBy("admin").uploadedAt(LocalDateTime.now())
                .build());
    }
}
