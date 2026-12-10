package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.EmailNotificationEvent;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RetestRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.email.EventNotificationEmailSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who hears about a risk acceptance request and its decision. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RiskAcceptanceNotificationTest extends TestContainersConfig {

    @Autowired private MockMvc mockMvc;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private RetestRepository retestRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private JwtService jwtService;

    @MockBean private StorageService storageService;
    @MockBean private NotificationService notificationService;
    @MockBean private EventNotificationEmailSender eventEmailSender;

    private static final String NO_EXPIRY = "{\"justification\":\"<p>Compensating control</p>\",\"noExpiry\":true}";

    private Organization org;
    private Application app;
    private Assessment assessment;
    private Vulnerability vuln;
    private User owner;
    private User remediationOwner;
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
                .thenAnswer(inv -> inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2));

        org = organizationRepository.save(Organization.builder().name("Org A").description("a").build());
        app = applicationRepository.save(Application.builder()
                .name("App One").description("test app").organizationId(org.getId())
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        assessment = assessmentRepository.save(Assessment.builder()
                .name("Assessment One").applicationId(app.getId()).organizationId(org.getId())
                .assessmentTypeId("type-1").status("Testing").createdAt(LocalDateTime.now()).build());

        List<String> ownerPerms = List.of(
                Permission.ASSESSMENTS_READ_OWNED.getPermission(),
                Permission.VULNERABILITIES_READ_OWNED.getPermission(),
                Permission.VULNERABILITIES_ACCEPT_RISK_OWNED.getPermission());
        Role ownerRole = roleRepository.save(Role.builder()
                .name("App Owner").permissions(ownerPerms).externalRole(true).build());
        owner = userRepository.save(User.builder()
                .username("app-owner").firstName("Olive").lastName("Owner").email("owner@client.com")
                .password("n/a").loginOption(LoginOption.NATIVE).roleIds(List.of(ownerRole.getId()))
                .isInternal(false).organizationId(org.getId())
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        app.setAssignedUsers(List.of(AssignedUser.builder()
                .userId(owner.getId()).displayName("Owner").email(owner.getEmail())
                .accessLevel("WRITE").build()));
        applicationRepository.save(app);
        ownerToken = token(owner.getUsername(), ownerPerms);

        Role adminRole = roleRepository.save(Role.builder()
                .name("SuperAdmin").permissions(List.of("super_admin")).build());
        userRepository.save(User.builder()
                .username("ra-admin").firstName("Ada").lastName("Admin").email("admin@faction.local")
                .password("n/a").loginOption(LoginOption.NATIVE).roleIds(List.of(adminRole.getId()))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
        adminToken = token("ra-admin", List.of("super_admin"));

        remediationOwner = saveUser("rem-owner");
        vuln = saveVuln(remediationOwner.getId());
    }

    @Test
    void request_notifiesRemediationOwner() throws Exception {
        request().andExpect(status().isOk());

        verify(notificationService).send(eq("rem-owner"), eq("Risk acceptance requested"), anyString(),
                eq("RISK_ACCEPTANCE"), eq("/vulnerabilities?vuln=" + vuln.getId()));
    }

    @Test
    void request_withoutOwner_notifiesOrgRemediationOwners() throws Exception {
        User orgOwner1 = saveUser("org-owner-1");
        User orgOwner2 = saveUser("org-owner-2");
        org.setRemediationOwnerIds(new ArrayList<>(List.of(orgOwner1.getId(), orgOwner2.getId())));
        organizationRepository.save(org);
        vuln.setRemediationOwnerId(null);
        vulnerabilityRepository.save(vuln);

        request().andExpect(status().isOk());

        verify(notificationService).send(eq("org-owner-1"), eq("Risk acceptance requested"), anyString(),
                eq("RISK_ACCEPTANCE"), anyString());
        verify(notificationService).send(eq("org-owner-2"), eq("Risk acceptance requested"), anyString(),
                eq("RISK_ACCEPTANCE"), anyString());
        verify(notificationService, never()).send(eq("rem-owner"), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void request_withOwner_doesNotNotifyOrgRemediationOwners() throws Exception {
        User orgOwner = saveUser("org-owner-1");
        org.setRemediationOwnerIds(new ArrayList<>(List.of(orgOwner.getId())));
        organizationRepository.save(org);

        request().andExpect(status().isOk());

        verify(notificationService, never()).send(eq("org-owner-1"), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void request_skipsDisabledRemediationOwner() throws Exception {
        remediationOwner.setDisabledAt(LocalDateTime.now());
        userRepository.save(remediationOwner);

        request().andExpect(status().isOk());

        verifyNoInteractions(notificationService);
    }

    @Test
    void approve_notifiesRequester() throws Exception {
        request().andExpect(status().isOk());
        decide("/approve", "{}").andExpect(status().isOk());

        verify(notificationService).send(eq("app-owner"), eq("Risk acceptance approved"), anyString(),
                eq("RISK_ACCEPTANCE"), eq("/vulnerabilities?vuln=" + vuln.getId()));
    }

    @Test
    void statusSetToException_approvesAndNotifiesRequester() throws Exception {
        request().andExpect(status().isOk());

        mockMvc.perform(patch(base() + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Exception\"}"))
                .andExpect(status().isOk());

        verify(notificationService).send(eq("app-owner"), eq("Risk acceptance approved"), anyString(),
                eq("RISK_ACCEPTANCE"), eq("/vulnerabilities?vuln=" + vuln.getId()));
    }

    @Test
    void reject_notifiesRequester() throws Exception {
        request().andExpect(status().isOk());
        decide("/reject", "{\"reason\":\"Not enough compensating controls\"}").andExpect(status().isOk());

        verify(notificationService).send(eq("app-owner"), eq("Risk acceptance rejected"), anyString(),
                eq("RISK_ACCEPTANCE"), eq("/vulnerabilities?vuln=" + vuln.getId()));
    }

    @Test
    void request_sendsRoutingEventWithoutOwners() throws Exception {
        request().andExpect(status().isOk());

        ArgumentCaptor<EventNotificationEmailSender.Event> captor =
                ArgumentCaptor.forClass(EventNotificationEmailSender.Event.class);
        verify(eventEmailSender).send(captor.capture());
        EventNotificationEmailSender.Event event = captor.getValue();
        assertThat(event.getEvent()).isEqualTo(EmailNotificationEvent.RISK_ACCEPTANCE_REQUESTED);
        assertThat(event.getKey()).isEqualTo("RISK_ACCEPTANCE_REQUESTED");
        assertThat(event.isIncludeRemediationOwners()).isFalse();
        assertThat(event.getSubject()).isEqualTo("Risk acceptance requested: XSS");
        assertThat(event.getDetails()).extracting(r -> r[0] + "=" + r[1])
                .contains("Finding=XSS", "Assessment=Assessment One", "Expiry=No expiry");
    }

    @Test
    void decisions_sendDecidedEvent_withReasonOnRejection() throws Exception {
        request().andExpect(status().isOk());
        decide("/reject", "{\"reason\":\"Too risky\"}").andExpect(status().isOk());

        ArgumentCaptor<EventNotificationEmailSender.Event> captor =
                ArgumentCaptor.forClass(EventNotificationEmailSender.Event.class);
        verify(eventEmailSender, times(2)).send(captor.capture());
        EventNotificationEmailSender.Event rejected = captor.getAllValues().get(1);
        assertThat(rejected.getEvent()).isEqualTo(EmailNotificationEvent.RISK_ACCEPTANCE_DECIDED);
        assertThat(rejected.isIncludeRemediationOwners()).isFalse();
        assertThat(rejected.getSubject()).isEqualTo("Risk acceptance rejected: XSS");
        assertThat(rejected.getDetails()).extracting(r -> r[0] + "=" + r[1]).contains("Reason=Too risky");
    }

    @Test
    void withdraw_sendsNothing() throws Exception {
        request().andExpect(status().isOk());
        clearInvocations(notificationService, eventEmailSender);

        mockMvc.perform(delete(base() + "/risk-acceptance")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        verifyNoInteractions(notificationService, eventEmailSender);
    }

    @Test
    void aNotificationFailureNeverFailsTheRequest() throws Exception {
        doThrow(new RuntimeException("push down")).when(notificationService)
                .send(anyString(), anyString(), anyString(), anyString(), anyString());
        doThrow(new RuntimeException("mail down")).when(eventEmailSender)
                .send(any(EventNotificationEmailSender.Event.class));

        request().andExpect(status().isOk());

        assertThat(vulnerabilityRepository.findById(vuln.getId()).orElseThrow().getExceptionRequestedBy())
                .isEqualTo("app-owner");
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private ResultActions request() throws Exception {
        return mockMvc.perform(post(base() + "/risk-acceptance")
                .header("Authorization", "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON).content(NO_EXPIRY));
    }

    private ResultActions decide(String path, String body) throws Exception {
        return mockMvc.perform(post(base() + "/risk-acceptance" + path)
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String base() {
        return "/api/v1/assessments/" + assessment.getId() + "/vulnerabilities/" + vuln.getId();
    }

    private String token(String username, List<String> perms) {
        return jwtService.generateToken(username, perms.stream().map(SimpleGrantedAuthority::new).toList());
    }

    private User saveUser(String username) {
        return userRepository.save(User.builder()
                .username(username).firstName(username).lastName("X").email(username + "@example.com")
                .password("n/a").loginOption(LoginOption.NATIVE).isInternal(true)
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }

    private Vulnerability saveVuln(String remediationOwnerId) {
        return vulnerabilityRepository.save(Vulnerability.builder()
                .name("XSS").severity(VulnerabilitySeverity.HIGH)
                .assessmentId(assessment.getId()).order(0)
                .openedAt(LocalDateTime.now()).status("Open")
                .remediationOwnerId(remediationOwnerId)
                .createdBy("system").lastUpdatedBy("system")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }
}
