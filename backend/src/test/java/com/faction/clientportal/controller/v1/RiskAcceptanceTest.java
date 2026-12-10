package com.faction.clientportal.controller.v1;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityComment;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RetestRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.scheduled.VulnerabilityPastDueJob;
import com.faction.clientportal.service.JwtService;
import com.faction.clientportal.service.RiskAcceptanceRules;
import com.faction.clientportal.service.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * App-owner risk acceptance: an external owner with WRITE access to an application requests it,
 * the security team approves or rejects, and internal editors can accept directly.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RiskAcceptanceTest extends TestContainersConfig {

    @Autowired private MockMvc mockMvc;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private RetestRepository retestRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private JwtService jwtService;
    @Autowired private VulnerabilityPastDueJob pastDueJob;

    @MockBean private StorageService storageService;

    private static final List<String> APP_OWNER_PERMS = List.of(
            Permission.APPLICATIONS_READ_OWNED.getPermission(),
            Permission.APPLICATIONS_CREATE_OWNED.getPermission(),
            Permission.ORGANIZATIONS_READ_OWNED.getPermission(),
            Permission.ASSESSMENTS_READ_OWNED.getPermission(),
            Permission.VULNERABILITIES_READ_OWNED.getPermission(),
            Permission.VULNERABILITIES_COMMENT_OWNED.getPermission(),
            Permission.VULNERABILITIES_RETEST_OWNED.getPermission(),
            Permission.REPORTING_DOWNLOAD_OWNED.getPermission(),
            Permission.SURVEYS_COMPLETE.getPermission());

    private static final List<String> OWNER_PERMS;

    static {
        List<String> perms = new ArrayList<>(APP_OWNER_PERMS);
        perms.add(Permission.VULNERABILITIES_ACCEPT_RISK_OWNED.getPermission());
        OWNER_PERMS = List.copyOf(perms);
    }

    private static final String NO_EXPIRY = "{\"justification\":\"<p>Compensating control</p>\",\"noExpiry\":true}";

    private Organization orgA;
    private Application app1;   // orgA
    private Application app3;   // orgB
    private Assessment assessment1;
    private Assessment assessment3;
    private Vulnerability vuln1;
    private Vulnerability vuln3;
    private User owner;
    private String ownerToken;
    private String adminToken;

    @BeforeEach
    void setUp() {
        retestRepository.deleteAll();
        vulnerabilityRepository.deleteAll();
        assessmentRepository.deleteAll();
        applicationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();

        when(storageService.buildKey(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> inv.getArgument(0) + "/" + inv.getArgument(1)
                        + "/" + inv.getArgument(2));

        orgA = organizationRepository.save(Organization.builder().name("Org A").description("a").build());
        Organization orgB = organizationRepository.save(Organization.builder().name("Org B").description("b").build());

        app1 = saveApp("App One", orgA.getId());
        saveApp("App Two", orgA.getId());
        app3 = saveApp("App Three", orgB.getId());

        assessment1 = saveAssessment("Assessment One", app1.getId(), orgA.getId());
        assessment3 = saveAssessment("Assessment Three", app3.getId(), orgB.getId());

        vuln1 = saveVuln("XSS", assessment1.getId());
        vuln3 = saveVuln("SQLi", assessment3.getId());

        Role role = roleRepository.save(Role.builder()
                .name("App Owner").permissions(OWNER_PERMS).externalRole(true).build());
        owner = userRepository.save(User.builder()
                .username("app-owner").firstName("Olive").lastName("Owner").email("owner@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE)
                .roleIds(List.of(role.getId()))
                .isInternal(false).organizationId(orgA.getId())
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
        ownerToken = token(owner.getUsername(), OWNER_PERMS);

        Role adminRole = roleRepository.save(Role.builder()
                .name("SuperAdmin").permissions(List.of("super_admin")).build());
        User admin = userRepository.save(User.builder()
                .username("ra-admin").firstName("Ada").lastName("Admin").email("admin@faction.local")
                .password("n/a").loginOption(LoginOption.NATIVE)
                .roleIds(List.of(adminRole.getId()))
                .isInternal(true)
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
        adminToken = token(admin.getUsername(), List.of("super_admin"));
    }

    // ── Request ─────────────────────────────────────────────────────────────

    @Test
    void writeAssignee_requests_findingStaysOpenAndPending() throws Exception {
        assignToApp(app1, "WRITE");
        LocalDateTime dueBefore = reload(vuln1).getDueAt();

        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(true))
                .andExpect(jsonPath("$.data.exceptionApproval").value("Requested"))
                .andExpect(jsonPath("$.data.status").value("Open"))
                .andExpect(jsonPath("$.data.exceptionNoExpiry").value(true))
                .andExpect(jsonPath("$.data.exceptionRequestedBy").value("app-owner"));

        Vulnerability v = reload(vuln1);
        assertThat(RiskAcceptanceRules.riskAcceptancePending(v)).isTrue();
        assertThat(v.getStatus()).isEqualTo("Open");
        assertThat(v.getDueAt()).isEqualTo(dueBefore);
        assertThat(v.getExceptionRequestedAt()).isNotNull();
        assertThat(v.getExceptionJustification()).isEqualTo("<p>Compensating control</p>");
        List<VulnerabilityComment> system = systemComments(v);
        assertThat(system).hasSize(1);
        assertThat(system.get(0).getContent())
                .contains("Risk acceptance requested")
                .contains("Olive Owner")
                .contains("No expiry");
    }

    @Test
    void request_sanitizesJustificationHtml() throws Exception {
        assignToApp(app1, "WRITE");

        request(ownerToken, assessment1, vuln1,
                "{\"justification\":\"<p>Ok</p><img src=x onerror=alert(1)><script>alert(2)</script>\",\"noExpiry\":true}")
                .andExpect(status().isOk());

        String stored = reload(vuln1).getExceptionJustification();
        assertThat(stored).contains("<p>Ok</p>").contains("<img");
        assertThat(stored).doesNotContain("onerror").doesNotContain("<script").doesNotContain("alert(2)");
    }

    @Test
    void readAssignee_isDenied() throws Exception {
        assignToApp(app1, "READ");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isForbidden());
        assertThat(reload(vuln1).getExceptionRequestedBy()).isNull();
    }

    @Test
    void unassignedApp_isDenied() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment3, vuln3, NO_EXPIRY).andExpect(status().isForbidden());
    }

    @Test
    void withoutPermission_isDenied() throws Exception {
        assignToApp(app1, "WRITE");
        request(token(owner.getUsername(), APP_OWNER_PERMS), assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isForbidden());
    }

    @Test
    void membershipModeOwner_noAppAssignments_isAllowed() throws Exception {
        // no application assignments: org membership on orgA grants write
        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(true));
        // ...but never outside the home organization
        request(ownerToken, assessment3, vuln3, NO_EXPIRY).andExpect(status().isForbidden());
    }

    @Test
    void request_requiresExactlyOneExpiryChoice() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1,
                "{\"justification\":\"j\",\"noExpiry\":true,\"expiryDate\":\"2030-01-01T00:00:00\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Choose an expiry date or No expiry"));
        request(ownerToken, assessment1, vuln1, "{\"justification\":\"j\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Choose an expiry date or No expiry"));
        request(ownerToken, assessment1, vuln1, "{\"noExpiry\":true}")
                .andExpect(status().isBadRequest());
        assertThat(reload(vuln1).getExceptionRequestedBy()).isNull();
    }

    @Test
    void requestTwice_conflicts() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A risk acceptance request is already pending"));
    }

    @Test
    void request_onApprovedException_is400() throws Exception {
        assignToApp(app1, "WRITE");
        accept(adminToken, "{\"justification\":\"j\",\"noExpiry\":true}").andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This finding already has an approved exception"));
    }

    @Test
    void request_onExceptionStatusWithUnapprovedApproval_is400_andLeavesFieldsUnchanged() throws Exception {
        assignToApp(app1, "WRITE");
        Vulnerability v = reload(vuln1);
        v.setStatus("Exception");
        v.setExceptionApproval("Open");
        v.setExceptionJustification("existing");
        vulnerabilityRepository.save(v);

        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This finding is already an exception"));

        Vulnerability after = reload(vuln1);
        assertThat(after.getStatus()).isEqualTo("Exception");
        assertThat(after.getExceptionApproval()).isEqualTo("Open");
        assertThat(after.getExceptionJustification()).isEqualTo("existing");
        assertThat(after.getExceptionNoExpiry()).isFalse();
        assertThat(after.getExceptionRequestedBy()).isNull();
        assertThat(after.getExceptionRequestedAt()).isNull();
        assertThat(after.getExceptionBeforeRequest()).isNull();
        assertThat(systemComments(after)).isEmpty();
    }

    @Test
    void request_onUnopenedOrClosedFinding_is400() throws Exception {
        assignToApp(app1, "WRITE");
        Vulnerability v = reload(vuln1);
        v.setClosedAt(LocalDateTime.now());
        v.setStatus("Closed");
        vulnerabilityRepository.save(v);
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isBadRequest());

        v = reload(vuln1);
        v.setClosedAt(null);
        v.setOpenedAt(null);
        v.setStatus("None");
        vulnerabilityRepository.save(v);
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isBadRequest());
    }

    // ── Withdraw ────────────────────────────────────────────────────────────

    @Test
    void withdraw_restoresPreviousExceptionValues() throws Exception {
        assignToApp(app1, "WRITE");
        LocalDateTime start = LocalDateTime.of(2026, 3, 4, 5, 6, 7);
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionNumber\":\"EX-1\",\"exceptionApproval\":\"Open\","
                                + "\"exceptionStartDate\":\"" + start + "\","
                                + "\"exceptionExpiryDate\":\"2031-02-03T00:00:00\","
                                + "\"exceptionJustification\":\"old\"}"))
                .andExpect(status().isOk());

        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        // the snapshot really went through the jsonb column
        Vulnerability pending = reload(vuln1);
        assertThat(pending.getExceptionBeforeRequest()).isNotNull();
        assertThat(pending.getExceptionBeforeRequest().getExceptionStartDate()).isEqualTo(start);
        assertThat(pending.getExceptionBeforeRequest().getExceptionNumber()).isEqualTo("EX-1");
        assertThat(pending.getExceptionNoExpiry()).isTrue();
        assertThat(pending.getExceptionExpiryDate()).isNull();

        mockMvc.perform(delete(base(assessment1, vuln1) + "/risk-acceptance")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(false))
                .andExpect(jsonPath("$.data.exceptionNumber").value("EX-1"))
                .andExpect(jsonPath("$.data.exceptionApproval").value("Open"));

        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionNumber()).isEqualTo("EX-1");
        assertThat(v.getExceptionApproval()).isEqualTo("Open");
        assertThat(v.getExceptionStartDate()).isEqualTo(start);
        assertThat(v.getExceptionExpiryDate()).isEqualTo(LocalDateTime.of(2031, 2, 3, 0, 0));
        assertThat(v.getExceptionJustification()).isEqualTo("old");
        assertThat(v.getExceptionNoExpiry()).isFalse();
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionRequestedAt()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
        assertThat(RiskAcceptanceRules.riskAcceptancePending(v)).isFalse();
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk acceptance request ended**: withdrawn by Olive Owner"));

        // nothing pending: a second withdraw is a no-op
        mockMvc.perform(delete(base(assessment1, vuln1) + "/risk-acceptance")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());
    }

    @Test
    void withdraw_byOtherExternalUser_isDenied_internalEditorAllowed() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        Role role = roleRepository.findAll().stream().filter(r -> "App Owner".equals(r.getName())).findFirst().orElseThrow();
        User other = userRepository.save(User.builder()
                .username("other-owner").email("other@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE)
                .roleIds(List.of(role.getId()))
                .isInternal(false).organizationId(orgA.getId())
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
        mockMvc.perform(delete(base(assessment1, vuln1) + "/risk-acceptance")
                        .header("Authorization", "Bearer " + token(other.getUsername(), OWNER_PERMS)))
                .andExpect(status().isForbidden());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();

        mockMvc.perform(delete(base(assessment1, vuln1) + "/risk-acceptance")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(false));
    }

    // ── Approve ─────────────────────────────────────────────────────────────

    @Test
    void approve_setsExceptionAndApproved_noExpiryNeverPastDue() throws Exception {
        assignToApp(app1, "WRITE");
        openedLongAgo(vuln1);
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        decide(adminToken, "/approve", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Exception"))
                .andExpect(jsonPath("$.data.exceptionApproval").value("Approved"))
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(false));

        Vulnerability v = reload(vuln1);
        assertThat(v.getStatus()).isEqualTo("Exception");
        assertThat(v.getExceptionNoExpiry()).isTrue();
        assertThat(v.getExceptionExpiryDate()).isNull();
        assertThat(v.getExceptionStartDate()).isNotNull();
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
        // no expiry, so the due date is the plain SLA date, never extended by an expiry
        assertThat(v.getDueAt()).isEqualTo(v.getOpenedAt().plusDays(60));
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk acceptance approved** by Ada Admin. Expiry: No expiry"));

        pastDueJob.markPastDueVulnerabilities();
        assertThat(reload(vuln1).getStatus()).isEqualTo("Exception");
    }

    @Test
    void approve_withOverrideExpiry_becomesPastDueAfterExpiry() throws Exception {
        assignToApp(app1, "WRITE");
        openedLongAgo(vuln1);
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        // today is the earliest expiry allowed; midnight today is already past
        LocalDateTime today = LocalDate.now().atStartOfDay();
        decide(adminToken, "/approve", "{\"expiryDate\":\"" + today + ":00\",\"justification\":\"edited\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Exception"))
                .andExpect(jsonPath("$.data.exceptionNoExpiry").value(false));

        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionExpiryDate()).isEqualTo(today);
        assertThat(v.getExceptionJustification()).isEqualTo("edited");
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk acceptance approved** by Ada Admin. Expiry: " + today.toLocalDate()));

        pastDueJob.markPastDueVulnerabilities();
        assertThat(reload(vuln1).getStatus()).isEqualTo("Past Due");
    }

    @Test
    void approve_overrideWithBothExpiryChoices_is400() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        decide(adminToken, "/approve", "{\"expiryDate\":\"2030-01-01T00:00:00\",\"noExpiry\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Choose an expiry date or No expiry"));
    }

    @Test
    void approve_handSetRequested_is400() throws Exception {
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionApproval\":\"Requested\"}"))
                .andExpect(status().isOk());
        decide(adminToken, "/approve", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("There is no pending risk acceptance request"));
    }

    // ── Reject ──────────────────────────────────────────────────────────────

    @Test
    void reject_requiresReason_andLeavesFindingOpen() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        decide(adminToken, "/reject", "{}").andExpect(status().isBadRequest());
        decide(adminToken, "/reject", "{\"reason\":\"  \"}").andExpect(status().isBadRequest());

        decide(adminToken, "/reject", "{\"reason\":\"Fix it instead\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exceptionApproval").value("Rejected"))
                .andExpect(jsonPath("$.data.status").value("Open"))
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(false));

        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionJustification()).isEqualTo("<p>Compensating control</p>");
        assertThat(v.getExceptionNoExpiry()).isTrue();
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk acceptance rejected** by Ada Admin: Fix it instead"));

        request(ownerToken, assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(true));
    }

    @Test
    void externalUser_cannotApproveOrReject() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        // even an external account whose role was granted edit permissions
        List<String> withEdit = new ArrayList<>(OWNER_PERMS);
        withEdit.add(Permission.VULNERABILITIES_EDIT_ALL.getPermission());
        String editingOwner = token(owner.getUsername(), withEdit);

        for (String t : List.of(ownerToken, editingOwner)) {
            decide(t, "/approve", "{}").andExpect(status().isForbidden());
            decide(t, "/reject", "{\"reason\":\"no\"}").andExpect(status().isForbidden());
            decide(t, "/accept", "{\"justification\":\"j\",\"noExpiry\":true}").andExpect(status().isForbidden());
        }
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();
    }

    // ── Direct accept ───────────────────────────────────────────────────────

    @Test
    void internalDirectAccept_isFinal() throws Exception {
        LocalDateTime expiry = LocalDateTime.of(2031, 6, 1, 0, 0);
        accept(adminToken, "{\"justification\":\"Accepted by the business\",\"expiryDate\":\"" + expiry + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("Exception"))
                .andExpect(jsonPath("$.data.exceptionApproval").value("Approved"))
                .andExpect(jsonPath("$.data.riskAcceptancePending").value(false));

        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionExpiryDate()).isEqualTo(expiry);
        assertThat(v.getExceptionNoExpiry()).isFalse();
        assertThat(v.getExceptionStartDate()).isNotNull();
        assertThat(v.getDueAt()).isEqualTo(expiry);
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk accepted** by Ada Admin. Expiry: 2031-06-01"));
    }

    @Test
    void internalDirectAccept_requiresJustificationAndOneExpiryChoice() throws Exception {
        accept(adminToken, "{\"noExpiry\":true}").andExpect(status().isBadRequest());
        accept(adminToken, "{\"justification\":\"j\"}").andExpect(status().isBadRequest());
    }

    @Test
    void internalDirectAccept_consumesPendingRequest() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        accept(adminToken, "{\"justification\":\"j\",\"noExpiry\":true}").andExpect(status().isOk());

        Vulnerability v = reload(vuln1);
        assertThat(v.getStatus()).isEqualTo("Exception");
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionRequestedAt()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
    }

    // ── Request ends when the finding changes another way ───────────────────

    private void requestAsOwner() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();
    }

    private void assertRequestEnded(String reasonFragment) {
        Vulnerability v = reload(vuln1);
        assertThat(RiskAcceptanceRules.riskAcceptancePending(v)).isFalse();
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .contains("Risk acceptance request ended").contains(reasonFragment));
    }

    @Test
    void closingFinding_endsPendingRequest() throws Exception {
        requestAsOwner();
        mockMvc.perform(patch(base(assessment1, vuln1) + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Closed\"}"))
                .andExpect(status().isOk());
        assertRequestEnded("closed by");

        mockMvc.perform(patch(base(assessment1, vuln1) + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Open\"}"))
                .andExpect(status().isOk());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isFalse();
    }

    @Test
    void passedRetest_endsPendingRequest() throws Exception {
        requestAsOwner();
        String created = mockMvc.perform(post("/api/v1/assessments/" + assessment1.getId() + "/retests")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vulnerabilityId\":\"" + vuln1.getId() + "\","
                                + "\"scheduledStartDate\":\"2026-04-01T09:00:00\","
                                + "\"scheduledEndDate\":\"2026-04-05T17:00:00\","
                                + "\"assignedAssessorIds\":[\"" + userRepository.findByUsername("ra-admin")
                                        .orElseThrow().getId() + "\"]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String retestId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(created).at("/data/id").asText();
        // scheduling alone does not decide the request
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();

        mockMvc.perform(post("/api/v1/retests/" + retestId + "/complete")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"result\":\"PASS\",\"comment\":\"fixed\"}"))
                .andExpect(status().isOk());
        assertRequestEnded("passed retest");
    }

    @Test
    void staffPatchChangingApproval_endsRequest_patchValuesWin() throws Exception {
        requestAsOwner();
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionApproval\":\"Approved\",\"exceptionNumber\":\"EX-9\"}"))
                .andExpect(status().isOk());
        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionNumber()).isEqualTo("EX-9");
        assertThat(v.getExceptionApproval()).isEqualTo("Approved");
        assertRequestEnded("edited by");
    }

    @Test
    void staffPatchKeepingRequested_leavesRequestPending() throws Exception {
        requestAsOwner();
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionApproval\":\"Requested\",\"exceptionNumber\":\"EX-10\","
                                + "\"exceptionNoExpiry\":true}"))
                .andExpect(status().isOk());
        Vulnerability v = reload(vuln1);
        assertThat(RiskAcceptanceRules.riskAcceptancePending(v)).isTrue();
        assertThat(v.getExceptionBeforeRequest()).isNotNull();
    }

    @Test
    void pastDueJob_keepsPendingRequest() throws Exception {
        openedLongAgo(vuln1);
        requestAsOwner();
        Vulnerability due = reload(vuln1);
        due.setDueAt(LocalDateTime.now().minusDays(1));
        vulnerabilityRepository.save(due);

        pastDueJob.markPastDueVulnerabilities();

        Vulnerability after = reload(vuln1);
        assertThat(after.getStatus()).isEqualTo("Past Due");
        assertThat(RiskAcceptanceRules.riskAcceptancePending(after)).isTrue();
    }

    @Test
    void deletedFinding_requestCleared() throws Exception {
        requestAsOwner();
        mockMvc.perform(delete(base(assessment1, vuln1))
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().is2xxSuccessful());
        Vulnerability v = reload(vuln1);
        assertThat(v.getDeletedAt()).isNotNull();
        assertThat(v.getExceptionRequestedBy()).isNull();
    }

    // ── Exception files ─────────────────────────────────────────────────────

    @Test
    void owner_canUploadExceptionFile_onWriteApp_only() throws Exception {
        assignToApp(app1, "WRITE");
        String body = "{\"fileName\":\"evidence.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":10}";

        mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files/prepare")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        mockMvc.perform(post(base(assessment3, vuln3) + "/exception-files/prepare")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileId\":\"f-1\",\"fileName\":\"evidence.pdf\","
                                + "\"contentType\":\"application/pdf\",\"fileSize\":10}"))
                .andExpect(status().isOk());
        assertThat(reload(vuln1).getExceptionFiles()).hasSize(1);

        mockMvc.perform(post(base(assessment3, vuln3) + "/exception-files")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileId\":\"f-3\",\"fileName\":\"evidence.pdf\","
                                + "\"contentType\":\"application/pdf\",\"fileSize\":10}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put(base(assessment3, vuln3) + "/exception-files/f-3/content")
                        .param("fileName", "evidence.pdf")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1, 2, 3}))
                .andExpect(status().isForbidden());
    }

    @Test
    void readAssignee_cannotUploadExceptionFile() throws Exception {
        assignToApp(app1, "READ");
        mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files/prepare")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"e.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":10}"))
                .andExpect(status().isForbidden());
    }


    // ── Final-review fixes ──────────────────────────────────────────────────

    @Test
    void organizationReadRole_cannotRequest() throws Exception {
        List<String> orgRead = List.of("organizations:read:org", "applications:read:org",
                "vulnerabilities:read:org", "assessments:read:org");
        Role role = roleRepository.save(Role.builder()
                .name("Organization Read").permissions(orgRead).externalRole(true).build());
        User reader = userRepository.save(User.builder()
                .username("org-reader").email("reader@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE)
                .roleIds(List.of(role.getId()))
                .isInternal(false).organizationId(orgA.getId())
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
        request(token(reader.getUsername(), orgRead), assessment1, vuln1, NO_EXPIRY)
                .andExpect(status().isForbidden());
        assertThat(reload(vuln1).getExceptionRequestedBy()).isNull();
    }

    @Test
    void markupOnlyJustification_is400_onRequestApproveAndAccept() throws Exception {
        assignToApp(app1, "WRITE");
        String scriptOnly = "{\"justification\":\"<script>x</script>\",\"noExpiry\":true}";
        request(ownerToken, assessment1, vuln1, scriptOnly)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A justification is required"));
        request(ownerToken, assessment1, vuln1, "{\"justification\":\"<p> &nbsp;</p>\",\"noExpiry\":true}")
                .andExpect(status().isBadRequest());
        assertThat(reload(vuln1).getExceptionRequestedBy()).isNull();

        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        decide(adminToken, "/approve", "{\"justification\":\"<script>x</script>\"}")
                .andExpect(status().isBadRequest());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();

        accept(adminToken, scriptOnly).andExpect(status().isBadRequest());
        // an image alone is content
        accept(adminToken, "{\"justification\":\"<img src=\\\"https://example.com/a.png\\\">\",\"noExpiry\":true}")
                .andExpect(status().isOk());
    }

    @Test
    void pastExpiry_is400_onRequestApproveAndAccept_todayAllowed() throws Exception {
        assignToApp(app1, "WRITE");
        String yesterday = LocalDate.now().minusDays(1).atStartOfDay() + ":00";
        String today = LocalDate.now().atStartOfDay() + ":00";
        String past = "{\"justification\":\"j\",\"expiryDate\":\"" + yesterday + "\"}";

        request(ownerToken, assessment1, vuln1, past)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The expiry date can't be in the past"));
        accept(adminToken, past).andExpect(status().isBadRequest());

        request(ownerToken, assessment1, vuln1, "{\"justification\":\"j\",\"expiryDate\":\"" + today + "\"}")
                .andExpect(status().isOk());
        decide(adminToken, "/approve", "{\"expiryDate\":\"" + yesterday + "\"}")
                .andExpect(status().isBadRequest());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();
    }

    @Test
    void decisions_needEditScopeOnTheFindings_notJustReadScope() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        // edits findings only on assessments it is assigned to, but reads every assessment
        List<String> readAllEditAssigned = List.of(
                Permission.ASSESSMENTS_READ_ALL.getPermission(),
                Permission.VULNERABILITIES_READ_ALL.getPermission(),
                Permission.VULNERABILITIES_EDIT_ASSESSMENT.getPermission());
        User pentester = internalUser("scoped-pentester");
        String scoped = token(pentester.getUsername(), readAllEditAssigned);
        decide(scoped, "/approve", "{}").andExpect(status().isForbidden());
        decide(scoped, "/reject", "{\"reason\":\"no\"}").andExpect(status().isForbidden());
        decide(scoped, "/accept", "{\"justification\":\"j\",\"noExpiry\":true}").andExpect(status().isForbidden());
        assertThat(RiskAcceptanceRules.riskAcceptancePending(reload(vuln1))).isTrue();

        // the Remediation-All shape (findings edit on everything, no assessments:edit) may decide
        User remediator = internalUser("remediator");
        String remediation = token(remediator.getUsername(), List.of(
                Permission.ASSESSMENTS_READ_ALL.getPermission(),
                Permission.VULNERABILITIES_READ_ALL.getPermission(),
                Permission.VULNERABILITIES_EDIT_ALL.getPermission()));
        decide(remediation, "/approve", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exceptionApproval").value("Approved"));
    }

    @Test
    void statusSetToException_approvesTheProposal() throws Exception {
        assignToApp(app1, "WRITE");
        LocalDateTime oldStart = LocalDateTime.of(2020, 1, 2, 3, 4, 5);
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionApproval\":\"Open\",\"exceptionStartDate\":\"" + oldStart + "\"}"))
                .andExpect(status().isOk());
        LocalDateTime expiry = LocalDate.now().plusDays(90).atStartOfDay();
        request(ownerToken, assessment1, vuln1,
                "{\"justification\":\"<p>Behind the VPN</p>\",\"expiryDate\":\"" + expiry + ":00\"}")
                .andExpect(status().isOk());

        mockMvc.perform(patch(base(assessment1, vuln1) + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Exception\"}"))
                .andExpect(status().isOk());

        Vulnerability v = reload(vuln1);
        assertThat(v.getStatus()).isEqualTo("Exception");
        assertThat(v.getExceptionApproval()).isEqualTo("Approved");
        assertThat(v.getExceptionJustification()).isEqualTo("<p>Behind the VPN</p>");
        assertThat(v.getExceptionExpiryDate()).isEqualTo(expiry);
        assertThat(v.getExceptionNoExpiry()).isFalse();
        assertThat(v.getExceptionRequestedBy()).isNull();
        assertThat(v.getExceptionRequestedAt()).isNull();
        assertThat(v.getExceptionBeforeRequest()).isNull();
        // a new exception starts on approval, not on the earlier one's start date
        assertThat(v.getExceptionStartDate().toLocalDate()).isEqualTo(LocalDate.now());
        assertThat(v.getDueAt()).isEqualTo(expiry);
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .isEqualTo("**Risk acceptance approved** by Ada Admin (status set to Exception). Expiry: "
                        + expiry.toLocalDate()));
    }

    @Test
    void approve_startsTheExceptionOnTheApprovalDate() throws Exception {
        assignToApp(app1, "WRITE");
        mockMvc.perform(patch(base(assessment1, vuln1) + "/exception")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"exceptionApproval\":\"Open\",\"exceptionStartDate\":\"2020-01-02T03:04:05\"}"))
                .andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        decide(adminToken, "/approve", "{}").andExpect(status().isOk());
        assertThat(reload(vuln1).getExceptionStartDate().toLocalDate()).isEqualTo(LocalDate.now());
    }

    @Test
    void owner_cannotOverwriteAStaffFile() throws Exception {
        assignToApp(app1, "WRITE");
        confirmFile(adminToken, "staff-1", "approval.pdf").andExpect(status().isOk());

        mockMvc.perform(put(base(assessment1, vuln1) + "/exception-files/staff-1/content")
                        .param("fileName", "approval.pdf")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{6, 6, 6}))
                .andExpect(status().isForbidden());
        confirmFile(ownerToken, "staff-1", "approval.pdf").andExpect(status().isForbidden());

        verify(storageService, never()).uploadStream(
                eq(assessment1.getId() + "/exceptions/" + vuln1.getId() + "/staff-1/approval.pdf"),
                any(), anyLong(), any());
        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionFiles()).hasSize(1);
        assertThat(v.getExceptionFiles().get(0).getUploadedBy()).isEqualTo("ra-admin");
        assertThat(v.getExceptionFiles().get(0).getFileSize()).isEqualTo(10L);

        // a fresh id is still fine while composing
        mockMvc.perform(put(base(assessment1, vuln1) + "/exception-files/own-1/content")
                        .param("fileName", "mine.pdf")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isOk());
    }

    @Test
    void fileNamesWithPathParts_areRefused_forEveryone() throws Exception {
        assignToApp(app1, "WRITE");
        for (String bad : List.of("../x.pdf", "a/b.pdf", "a\\\\b.pdf", "..")) {
            for (String t : List.of(ownerToken, adminToken)) {
                mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files/prepare")
                                .header("Authorization", "Bearer " + t)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fileName\":\"" + bad + "\",\"contentType\":\"application/pdf\",\"fileSize\":10}"))
                        .andExpect(status().isBadRequest());
                confirmFile(t, "f-bad", bad).andExpect(status().isBadRequest());
            }
        }
        mockMvc.perform(put(base(assessment1, vuln1) + "/exception-files/f-bad/content")
                        .param("fileName", "../../other/evil.pdf")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isBadRequest());
        assertThat(reload(vuln1).getExceptionFiles()).isNullOrEmpty();
    }

    @Test
    void owner_cannotUploadOnAnApprovedException() throws Exception {
        assignToApp(app1, "WRITE");
        accept(adminToken, "{\"justification\":\"j\",\"noExpiry\":true}").andExpect(status().isOk());

        mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files/prepare")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"e.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":10}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(base(assessment1, vuln1) + "/exception-files/new-1/content")
                        .param("fileName", "e.pdf")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1}))
                .andExpect(status().isBadRequest());
        confirmFile(ownerToken, "new-1", "e.pdf").andExpect(status().isBadRequest());
        assertThat(reload(vuln1).getExceptionFiles()).isNullOrEmpty();

        // staff still can
        confirmFile(adminToken, "staff-2", "signed.pdf").andExpect(status().isOk());
    }

    @Test
    void owner_deletesOwnFile_butNotAStaffFile() throws Exception {
        assignToApp(app1, "WRITE");
        confirmFile(adminToken, "staff-1", "approval.pdf").andExpect(status().isOk());
        confirmFile(ownerToken, "own-1", "mine.pdf").andExpect(status().isOk());

        mockMvc.perform(delete(base(assessment1, vuln1) + "/exception-files/staff-1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(base(assessment1, vuln1) + "/exception-files/own-1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        verify(storageService).deleteObject(assessment1.getId() + "/exceptions/" + vuln1.getId() + "/own-1/mine.pdf");
        verify(storageService, never()).deleteObject(
                assessment1.getId() + "/exceptions/" + vuln1.getId() + "/staff-1/approval.pdf");
        assertThat(reload(vuln1).getExceptionFiles()).extracting(f -> f.getId()).containsExactly("staff-1");
    }

    @Test
    void owner_cannotDeleteOwnFile_onceTheExceptionIsApproved() throws Exception {
        assignToApp(app1, "WRITE");
        confirmFile(ownerToken, "own-1", "mine.pdf").andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        decide(adminToken, "/approve", "{}").andExpect(status().isOk());

        mockMvc.perform(delete(base(assessment1, vuln1) + "/exception-files/own-1")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isBadRequest());
        assertThat(reload(vuln1).getExceptionFiles()).hasSize(1);
    }

    @Test
    void withdraw_removesTheFilesAttachedForTheRequest() throws Exception {
        assignToApp(app1, "WRITE");
        confirmFile(adminToken, "staff-1", "approval.pdf").andExpect(status().isOk());

        // an earlier, rejected request's evidence stays as its record
        confirmFile(ownerToken, "old-1", "old.pdf").andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        decide(adminToken, "/reject", "{\"reason\":\"no\"}").andExpect(status().isOk());

        // composed with a file, then another added while pending
        confirmFile(ownerToken, "new-1", "new.pdf").andExpect(status().isOk());
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());
        confirmFile(ownerToken, "new-2", "more.pdf").andExpect(status().isOk());

        mockMvc.perform(delete(base(assessment1, vuln1) + "/risk-acceptance")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        Vulnerability v = reload(vuln1);
        assertThat(v.getExceptionFiles()).extracting(f -> f.getId()).containsExactlyInAnyOrder("staff-1", "old-1");
        String prefix = assessment1.getId() + "/exceptions/" + vuln1.getId() + "/";
        verify(storageService).deleteObject(prefix + "new-1/new.pdf");
        verify(storageService).deleteObject(prefix + "new-2/more.pdf");
        verify(storageService, never()).deleteObject(prefix + "old-1/old.pdf");
        verify(storageService, never()).deleteObject(prefix + "staff-1/approval.pdf");
        assertThat(systemComments(v)).anySatisfy(c -> assertThat(c.getContent())
                .startsWith("**Risk acceptance request ended**: withdrawn by Olive Owner")
                .contains("new.pdf").contains("more.pdf"));
    }

    @Test
    void anotherOwner_cannotUploadWhileSomeoneElsesRequestIsPending() throws Exception {
        assignToApp(app1, "WRITE");
        request(ownerToken, assessment1, vuln1, NO_EXPIRY).andExpect(status().isOk());

        Role role = roleRepository.findAll().stream().filter(r -> "App Owner".equals(r.getName())).findFirst().orElseThrow();
        User other = userRepository.save(User.builder()
                .username("other-owner").email("other@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE)
                .roleIds(List.of(role.getId()))
                .isInternal(false).organizationId(orgA.getId())
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
        app1.setAssignedUsers(List.of(
                AssignedUser.builder().userId(owner.getId()).displayName("Owner").email(owner.getEmail())
                        .accessLevel("WRITE").build(),
                AssignedUser.builder().userId(other.getId()).displayName("Other").email(other.getEmail())
                        .accessLevel("WRITE").build()));
        applicationRepository.save(app1);

        confirmFile(token(other.getUsername(), OWNER_PERMS), "x-1", "x.pdf").andExpect(status().isForbidden());
        confirmFile(ownerToken, "mine-1", "mine.pdf").andExpect(status().isOk());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private ResultActions confirmFile(String token, String fileId, String fileName) throws Exception {
        return mockMvc.perform(post(base(assessment1, vuln1) + "/exception-files")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileId\":\"" + fileId + "\",\"fileName\":\"" + fileName + "\","
                        + "\"contentType\":\"application/pdf\",\"fileSize\":10}"));
    }

    private User internalUser(String username) {
        return userRepository.save(User.builder()
                .username(username).firstName(username).lastName("X").email(username + "@faction.local")
                .password("n/a").loginOption(LoginOption.NATIVE).isInternal(true)
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
    }

    private String token(String username, List<String> perms) {
        return jwtService.generateToken(username, perms.stream().map(SimpleGrantedAuthority::new).toList());
    }

    private String base(Assessment a, Vulnerability v) {
        return "/api/v1/assessments/" + a.getId() + "/vulnerabilities/" + v.getId();
    }

    private ResultActions request(String token, Assessment a, Vulnerability v, String body) throws Exception {
        return mockMvc.perform(post(base(a, v) + "/risk-acceptance")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions decide(String token, String path, String body) throws Exception {
        return mockMvc.perform(post(base(assessment1, vuln1) + "/risk-acceptance" + path)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions accept(String token, String body) throws Exception {
        return decide(token, "/accept", body);
    }

    private Vulnerability reload(Vulnerability v) {
        return vulnerabilityRepository.findById(v.getId()).orElseThrow();
    }

    private List<VulnerabilityComment> systemComments(Vulnerability v) {
        return v.getComments() == null ? List.of()
                : v.getComments().stream().filter(VulnerabilityComment::isSystemGenerated).toList();
    }

    /** Opened 100 days ago: past the default 60-day HIGH SLA. */
    private void openedLongAgo(Vulnerability vuln) {
        Vulnerability v = reload(vuln);
        v.setOpenedAt(LocalDateTime.now().minusDays(100));
        vulnerabilityRepository.save(v);
    }

    private void assignToApp(Application app, String accessLevel) {
        app.setAssignedUsers(List.of(AssignedUser.builder()
                .userId(owner.getId()).displayName("Owner").email(owner.getEmail())
                .accessLevel(accessLevel).build()));
        applicationRepository.save(app);
    }

    private Application saveApp(String name, String orgId) {
        return applicationRepository.save(Application.builder()
                .name(name).description("test app").organizationId(orgId)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build());
    }

    private Assessment saveAssessment(String name, String appId, String orgId) {
        return assessmentRepository.save(Assessment.builder()
                .name(name).applicationId(appId).organizationId(orgId)
                .assessmentTypeId("type-1").status("Testing")
                .createdAt(LocalDateTime.now())
                .build());
    }

    private Vulnerability saveVuln(String name, String assessmentId) {
        return vulnerabilityRepository.save(Vulnerability.builder()
                .name(name).severity(VulnerabilitySeverity.HIGH)
                .assessmentId(assessmentId).order(0)
                .openedAt(LocalDateTime.now()).status("Open")
                .createdBy("system").lastUpdatedBy("system")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .build());
    }
}
