package com.faction.clientportal.service;

import com.faction.clientportal.audit.UserActivityLogRepository;
import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.OrganizationDashboardConfigDto;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.OrganizationDashboardConfigRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.testsupport.TrackingFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrganizationDashboardConfigTest extends TestContainersConfig {

    private static final String URL = "/api/v1/organization-dashboard/config";

    @Autowired private OrganizationDashboardConfigService service;
    @Autowired private OrganizationDashboardConfigRepository repository;
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private UserActivityLogRepository activityLog;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private ApplicationContext context;

    private String adminToken;
    private String managerToken;
    private String readerToken;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        activityLog.deleteAll();
        User admin = user("orgdash-config-admin", role("OrgDashConfigSuperAdmin", "super_admin"));
        User manager = user("orgdash-config-manager", role("OrgDashConfigManager", "assessments:read:all"));
        User reader = user("orgdash-config-reader", role("OrgDashConfigReader", "vulnerabilities:read:org"));
        adminToken = jwtService.generateToken(admin.getUsername(), List.of(new SimpleGrantedAuthority("super_admin")));
        managerToken = jwtService.generateToken(manager.getUsername(),
                List.of(new SimpleGrantedAuthority("assessments:read:all")));
        readerToken = jwtService.generateToken(reader.getUsername(),
                List.of(new SimpleGrantedAuthority("vulnerabilities:read:org")));
    }

    /**
     * Other suites share the database: the override is turned back on through the service, so
     * excepted findings get their extended due dates back, not just the row reset.
     */
    @AfterEach
    void exceptionsOverrideSlaAgain() {
        service.update(new OrganizationDashboardConfigDto(true, false, true), null);
    }

    private Role role(String name, String permission) {
        return roleRepository.findByName(name).orElseGet(() -> roleRepository.save(Role.builder()
                .name(name).permissions(List.of(permission)).build()));
    }

    private User user(String username, Role role) {
        return userRepository.findByUsername(username).orElseGet(() -> userRepository.save(User.builder()
                .username(username).firstName("Test").lastName("User").email(username + "@test.com")
                .password(passwordEncoder.encode("password")).loginOption(LoginOption.NATIVE)
                .roleIds(List.of(role.getId())).isInternal(true).createdAt(LocalDateTime.now())
                .failedLoginAttempts(0).build()));
    }


    @Test
    void defaultsWhenNoRowExists() {
        assertThat(service.get()).isEqualTo(new OrganizationDashboardConfigDto(true, false, true));
        assertThat(service.exceptionsTrackedAsOpen()).isFalse();
    }

    @Test
    void updatePersistsAndReadsBack() {
        var auth = new UsernamePasswordAuthenticationToken("orgdash-config-admin", null, List.of());

        OrganizationDashboardConfigDto saved = service.update(new OrganizationDashboardConfigDto(false, true, false), auth);

        assertThat(saved).isEqualTo(new OrganizationDashboardConfigDto(false, true, false));
        assertThat(service.get()).isEqualTo(new OrganizationDashboardConfigDto(false, true, false));
        // Override off: an exception no longer changes how a finding is tracked.
        assertThat(service.exceptionsTrackedAsOpen()).isTrue();
    }

    @Test
    void putRequiresSuperAdmin() throws Exception {
        String body = "{\"showExceptions\":false,\"showPlannedRemediation\":true,\"exceptionsOverrideSla\":false}";

        mockMvc.perform(put(URL).header("Authorization", "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(put(URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.showExceptions").value(false))
                .andExpect(jsonPath("$.data.showPlannedRemediation").value(true))
                .andExpect(jsonPath("$.data.exceptionsOverrideSla").value(false));
    }

    @Test
    void putRejectsABodyMissingAField() throws Exception {
        // A missing boolean must not read as false: that would silently turn the override off.
        for (String body : List.of(
                "{\"showExceptions\":true,\"showPlannedRemediation\":false}",
                "{\"showPlannedRemediation\":false,\"exceptionsOverrideSla\":true}",
                "{\"showExceptions\":true,\"exceptionsOverrideSla\":true}",
                "{\"showExceptions\":true,\"showPlannedRemediation\":false,\"exceptionsOverrideSla\":null}")) {
            mockMvc.perform(put(URL).header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }

        assertThat(repository.findAll()).isEmpty();
        assertThat(service.get()).isEqualTo(new OrganizationDashboardConfigDto(true, false, true));
    }

    @Test
    void getIsOpenToDashboardReaders() throws Exception {
        mockMvc.perform(get(URL).header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.showExceptions").value(true))
                .andExpect(jsonPath("$.data.showPlannedRemediation").value(false))
                .andExpect(jsonPath("$.data.exceptionsOverrideSla").value(true));
    }

    @Test
    void updateIsActivityLoggedWithOldAndNewValues() throws Exception {
        mockMvc.perform(put(URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showExceptions\":false,\"showPlannedRemediation\":false,"
                                + "\"exceptionsOverrideSla\":true}"))
                .andExpect(status().isOk());

        assertThat(activityLog.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("organizational dashboard settings");
            assertThat(row.getChanges()).anySatisfy(change -> {
                assertThat(change.field()).isEqualTo("Show exceptions");
                assertThat(change.before()).isNotEqualTo(change.after());
            });
        });

        activityLog.deleteAll();
        mockMvc.perform(put(URL).header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"showExceptions\":false,\"showPlannedRemediation\":true,"
                                + "\"exceptionsOverrideSla\":true}"))
                .andExpect(status().isOk());

        assertThat(activityLog.findAll()).singleElement().satisfies(row ->
                assertThat(row.getChanges()).singleElement().satisfies(change -> {
                    assertThat(change.field()).isEqualTo("Show planned remediation");
                    assertThat(change.before()).isNotEqualTo(change.after());
                }));
    }

    @Test
    void flippingTheFlagRecalculatesExceptedDueDates() {
        TrackingFixture fixture = new TrackingFixture(context);
        String assessment = fixture.seed().assessmentAId();
        LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        LocalDateTime opened = now.minusDays(90);
        LocalDateTime expiry = now.plusDays(100);
        Vulnerability excepted = fixture.finding(assessment, "excepted", VulnerabilitySeverity.HIGH, "Exception", opened);
        excepted.setExceptionExpiryDate(expiry);
        String exceptedId = fixture.save(excepted);
        Vulnerability closed = fixture.finding(assessment, "closed-excepted", VulnerabilitySeverity.HIGH, "Exception", opened);
        closed.setExceptionExpiryDate(expiry);
        closed.setClosedAt(LocalDateTime.now().minusDays(1));
        String closedId = fixture.save(closed);
        var auth = new UsernamePasswordAuthenticationToken("orgdash-config-admin", null, List.of());

        assertThat(dueAt(exceptedId)).isEqualTo(expiry);
        assertThat(dueAt(closedId)).isNull();

        service.update(new OrganizationDashboardConfigDto(true, false, false), auth);

        // Workflow A's HIGH SLA is 60 days.
        assertThat(dueAt(exceptedId)).isEqualTo(opened.plusDays(60));
        assertThat(dueAt(closedId)).isNull();

        service.update(new OrganizationDashboardConfigDto(true, false, true), auth);

        assertThat(dueAt(exceptedId)).isEqualTo(expiry);
        assertThat(dueAt(closedId)).isNull();
    }

    private LocalDateTime dueAt(String id) {
        LocalDateTime due = vulnerabilityRepository.findById(id).orElseThrow().getDueAt();
        return due == null ? null : due.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    }
}
