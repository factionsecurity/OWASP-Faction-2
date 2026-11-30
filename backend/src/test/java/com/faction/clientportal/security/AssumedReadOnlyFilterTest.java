package com.faction.clientportal.security;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Notification;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityComment;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApiKeyRepository;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.EmailReplyTokenRepository;
import com.faction.clientportal.repository.MentionQueueRepository;
import com.faction.clientportal.repository.NotificationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Viewing the app as a client role is read-only; viewing it as an internal role is not. And no
 * API keys can be minted or listed while any role is assumed.
 *
 * <p>The client-role token here carries exactly the authorities a real portal user holds
 * ({@link #CLIENT_PERMS}), and {@link #ordinaryExternalUserIsNotAffected} makes every refused
 * request again with a real external user holding that same set — so each 403 is the filter's,
 * not a missing permission's.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AssumedReadOnlyFilterTest extends TestContainersConfig {

    private static final String REFUSAL = "{\"message\":\"Read-only while viewing as a client role.\"}";

    /** What the seeded "Organization Read" and "App Owner" client roles hold, plus org-level edit. */
    private static final List<String> CLIENT_PERMS = List.of(
            Permission.ORGANIZATIONS_READ_ORG.getPermission(),
            Permission.ORGANIZATIONS_READ_OWNED.getPermission(),
            Permission.APPLICATIONS_READ_ORG.getPermission(),
            Permission.APPLICATIONS_EDIT_ORG.getPermission(),
            Permission.ASSESSMENTS_READ_ORG.getPermission(),
            Permission.VULNERABILITIES_READ_ORG.getPermission(),
            Permission.VULNERABILITIES_COMMENT_ORG.getPermission());

    private static final String MENTION =
            "<p>Over to <span class=\"mention\" data-username=\"mentioned\">@mentioned</span></p>";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private MentionQueueRepository mentionQueueRepository;
    @Autowired private EmailReplyTokenRepository emailReplyTokenRepository;
    @Autowired private ApiKeyRepository apiKeyRepository;

    private User admin;
    private User client;
    private Organization orgA;
    private Assessment assessment;
    private Vulnerability vuln;
    private Notification adminNotification;
    private Notification clientNotification;

    private String clientAssumption;
    private String internalAssumption;
    private String externalUserToken;

    @BeforeEach
    void setUp() {
        apiKeyRepository.deleteAll();
        notificationRepository.deleteAll();
        mentionQueueRepository.deleteAll();
        emailReplyTokenRepository.deleteAll();
        vulnerabilityRepository.deleteAll();
        assessmentRepository.deleteAll();
        applicationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();

        Role clientRole = roleRepository.save(Role.builder()
                .name("Client").permissions(CLIENT_PERMS).externalRole(true).build());
        Role internalRole = roleRepository.save(Role.builder()
                .name("Staff").permissions(List.of(Permission.VULNERABILITIES_READ_ALL.getPermission())).build());

        admin = saveUser("admin", true);
        client = saveUser("client", false);
        saveUser("watcher", true);
        saveUser("mentioned", true);

        orgA = organizationRepository.save(Organization.builder().name("A").description("d")
                .assignedUsers(new ArrayList<>(List.of(
                        AssignedUser.builder().userId(admin.getId()).displayName("admin").accessLevel("WRITE").build(),
                        AssignedUser.builder().userId(client.getId()).displayName("client").accessLevel("WRITE").build())))
                .build());
        client.setOrganizationIds(new ArrayList<>(List.of(orgA.getId())));
        client = userRepository.save(client);

        Application app = applicationRepository.save(Application.builder()
                .name("appA").organizationId(orgA.getId()).build());
        assessment = assessmentRepository.save(Assessment.builder()
                .name("Assessment").applicationId(app.getId()).organizationId(orgA.getId())
                .assessmentTypeId("type-1").status("Testing").createdAt(LocalDateTime.now()).build());
        vuln = vulnerabilityRepository.save(Vulnerability.builder()
                .name("XSS").severity(VulnerabilitySeverity.HIGH)
                .assessmentId(assessment.getId()).order(0)
                .status("Open").openedAt(LocalDateTime.now())
                .createdBy("system").lastUpdatedBy("system")
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now())
                .comments(new ArrayList<>(List.of(comment("c-admin", "admin"), comment("c-client", "client"))))
                .subscribers(new ArrayList<>(List.of("watcher")))
                .build());

        adminNotification = notificationRepository.save(unread("admin"));
        clientNotification = notificationRepository.save(unread("client"));

        clientAssumption = assumed(CLIENT_PERMS, new AssumedRole(clientRole.getId(), orgA.getId(), null));
        internalAssumption = assumed(List.of(
                        Permission.VULNERABILITIES_READ_ALL.getPermission(),
                        Permission.ASSESSMENTS_READ_ALL.getPermission(),
                        Permission.APIKEYS_CREATE_SELF.getPermission(),
                        Permission.APIKEYS_READ_SELF.getPermission()),
                new AssumedRole(internalRole.getId(), null, null));
        externalUserToken = jwtService.generateToken("client",
                CLIENT_PERMS.stream().map(SimpleGrantedAuthority::new).toList());
    }

    @Test
    void clientAssumptionCanRead() throws Exception {
        mockMvc.perform(get("/api/v1/assessments/{aid}/vulnerabilities", assessment.getId())
                        .header("Authorization", "Bearer " + clientAssumption))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(vuln.getId()));
    }

    @Test
    void clientAssumptionCannotComment() throws Exception {
        postComment(clientAssumption, "From the client view")
                .andExpect(status().isForbidden())
                .andExpect(content().json(REFUSAL, true));

        assertThat(reloadVuln().getComments()).extracting(VulnerabilityComment::getId)
                .containsExactly("c-admin", "c-client");
    }

    @Test
    void clientAssumptionCannotPutPatchDelete() throws Exception {
        // PUT: organization edit is granted by the admin's own WRITE assignment on A.
        putOrganization(clientAssumption, "Renamed")
                .andExpect(status().isForbidden())
                .andExpect(content().json(REFUSAL, true));
        // PATCH: marking one of the admin's own notifications read.
        patchNotificationRead(clientAssumption, adminNotification)
                .andExpect(status().isForbidden())
                .andExpect(content().json(REFUSAL, true));
        // DELETE: the admin's own comment.
        deleteComment(clientAssumption, "c-admin")
                .andExpect(status().isForbidden())
                .andExpect(content().json(REFUSAL, true));

        assertThat(organizationRepository.findById(orgA.getId()).orElseThrow().getName()).isEqualTo("A");
        assertThat(notificationRepository.findById(adminNotification.getId()).orElseThrow().isRead()).isFalse();
        assertThat(reloadVuln().getComments()).extracting(VulnerabilityComment::getId).contains("c-admin");
    }

    @Test
    void clientAssumptionCannotUploadMultipart() throws Exception {
        uploadProfileImage(clientAssumption)
                .andExpect(status().isForbidden())
                .andExpect(content().json(REFUSAL, true));

        assertThat(userRepository.findById(admin.getId()).orElseThrow().getProfileImageId()).isNull();
    }

    @Test
    void refusedWriteSendsNoNotification() throws Exception {
        long notifications = notificationRepository.count();

        postComment(clientAssumption, MENTION).andExpect(status().isForbidden());

        assertThat(notificationRepository.count()).isEqualTo(notifications);
        assertThat(mentionQueueRepository.count()).isZero();
        assertThat(emailReplyTokenRepository.count()).isZero();
        assertThat(reloadVuln().getSubscribers()).containsExactly("watcher");
    }

    @Test
    void notificationStreamStillOpens() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/stream")
                        .header("Authorization", "Bearer " + clientAssumption))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted());
    }

    @Test
    void logoutStillWorks() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + clientAssumption))
                .andExpect(status().isOk());
    }

    @Test
    void internalAssumptionCanWrite() throws Exception {
        postComment(internalAssumption, "From the staff view").andExpect(status().isOk());

        assertThat(reloadVuln().getComments()).hasSize(3);
    }

    @Test
    void ordinaryExternalUserIsNotAffected() throws Exception {
        // Every request the client assumption is refused, with the same authorities.
        postComment(externalUserToken, MENTION).andExpect(status().isOk());
        putOrganization(externalUserToken, "Renamed").andExpect(status().isOk());
        patchNotificationRead(externalUserToken, clientNotification).andExpect(status().isOk());
        deleteComment(externalUserToken, "c-client").andExpect(status().isOk());
        uploadProfileImage(externalUserToken).andExpect(status().isOk());

        // ...and the comment reached people, so the refused one's silence means something.
        assertThat(notificationRepository.findAll())
                .anyMatch(n -> n.getUsername().equals("watcher") && "COMMENT_ADDED".equals(n.getType()));
        assertThat(mentionQueueRepository.count()).isPositive();
        assertThat(organizationRepository.findById(orgA.getId()).orElseThrow().getName()).isEqualTo("Renamed");
        assertThat(notificationRepository.findById(clientNotification.getId()).orElseThrow().isRead()).isTrue();
        assertThat(userRepository.findById(client.getId()).orElseThrow().getProfileImageId()).isNotNull();
    }

    @Test
    void apiKeysRefusedWhileAssumed() throws Exception {
        mockMvc.perform(post("/api/v1/api-keys")
                        .header("Authorization", "Bearer " + internalAssumption)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "assumed key"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/api-keys")
                        .header("Authorization", "Bearer " + internalAssumption))
                .andExpect(status().isForbidden());

        assertThat(apiKeyRepository.count()).isZero();
    }

    // ── requests ────────────────────────────────────────────────────────────────

    private ResultActions postComment(String token, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/assessments/{aid}/vulnerabilities/{id}/comments",
                        assessment.getId(), vuln.getId())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("content", content))));
    }

    private ResultActions putOrganization(String token, String name) throws Exception {
        return mockMvc.perform(put("/api/v1/organizations/{id}", orgA.getId())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("name", name, "description", "d"))));
    }

    private ResultActions patchNotificationRead(String token, Notification notification) throws Exception {
        return mockMvc.perform(patch("/api/v1/notifications/{id}/read", notification.getId())
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions deleteComment(String token, String commentId) throws Exception {
        return mockMvc.perform(delete("/api/v1/assessments/{aid}/vulnerabilities/{id}/comments/{cid}",
                        assessment.getId(), vuln.getId(), commentId)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions uploadProfileImage(String token) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", new byte[]{1, 2, 3});
        return mockMvc.perform(multipart("/api/v1/users/me/profile-image").file(file)
                .header("Authorization", "Bearer " + token));
    }

    // ── fixtures ────────────────────────────────────────────────────────────────

    private String assumed(List<String> authorities, AssumedRole role) {
        return jwtTokenProvider.generateAssumedToken("admin", authorities, role,
                new Date(System.currentTimeMillis() + 600_000));
    }

    private User saveUser(String username, boolean internal) {
        return userRepository.save(User.builder()
                .username(username).firstName(username).lastName("User")
                .email(username + "@test.com").password("x")
                .loginOption(LoginOption.NATIVE).isInternal(internal)
                .createdAt(LocalDateTime.now()).failedLoginAttempts(0)
                .build());
    }

    private static VulnerabilityComment comment(String id, String author) {
        return VulnerabilityComment.builder().id(id).authorId(author).authorName(author)
                .content("by " + author).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    private static Notification unread(String username) {
        return Notification.builder().username(username).title("T").message("M").type("MENTION")
                .read(false).createdAt(LocalDateTime.now()).build();
    }

    private Vulnerability reloadVuln() {
        return vulnerabilityRepository.findById(vuln.getId()).orElseThrow();
    }
}
