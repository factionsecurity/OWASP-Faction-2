package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.AiProviderType;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.EmailReplyToken;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.MentionTargetType;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Retest;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.Team;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.AiProviderConfigRepository;
import com.faction.clientportal.repository.ApiKeyRepository;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.AssessmentWorkflowRepository;
import com.faction.clientportal.repository.EmailReplyTokenRepository;
import com.faction.clientportal.repository.InlineImageRepository;
import com.faction.clientportal.repository.NotificationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RetestRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.TeamRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.JwtService;
import com.faction.clientportal.testsupport.TestWorkflows;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * How an activity row reads to an auditor: the full summary line of one representative handler of
 * each kind whose wording the defaults would get wrong — an action endpoint, a nested resource, a
 * record named only through another, an upload, a bulk action.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActivitySummaryTest extends TestContainersConfig {

    private static final String CONTEXT = "Acme Web / Q4 Pentest";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserActivityLogRepository logs;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private TeamRepository teamRepository;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private AiProviderConfigRepository aiProviderRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private SubOrganizationRepository subOrganizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentTypeRepository assessmentTypeRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentWorkflowRepository workflowRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private RetestRepository retestRepository;
    @Autowired private InlineImageRepository inlineImageRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private EmailReplyTokenRepository replyTokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private String token;
    private final List<String> aiProviderIds = new ArrayList<>();
    private User alice;
    private Organization organization;
    private Assessment assessment;
    private Vulnerability vulnerability;

    @BeforeEach
    void setUp() {
        clean();
        Role admin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(new ArrayList<>(List.of("super_admin"))).build());
        User adminUser = user("admin", "Ada", "Admin", admin);
        token = jwtService.generateToken(adminUser.getUsername(), List.of(new SimpleGrantedAuthority("super_admin")));
        alice = user("alice", "Alice", "Smith", null);

        if (workflowRepository.findById(AssessmentWorkflow.DEFAULT_ID).isEmpty()) {
            workflowRepository.save(AssessmentWorkflow.defaultWorkflowBuilder()
                    .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        }
        organization = organizationRepository.save(Organization.builder().name("Acme").description("d").build());
        Application app = applicationRepository.save(Application.builder().name("Acme Web").description("d")
                .organizationId(organization.getId()).createdAt(LocalDateTime.now()).build());
        AssessmentType type = assessmentTypeRepository.save(AssessmentType.builder().name("Pentest")
                .description("d").createdAt(LocalDateTime.now()).build());
        assessment = assessmentRepository.save(Assessment.builder().name("Q4 Pentest")
                .applicationId(app.getId()).assessmentTypeId(type.getId()).organizationId(organization.getId())
                .fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).status("Testing")
                .assessorIds(new ArrayList<>()).createdAt(LocalDateTime.now()).build());
        vulnerability = vulnerabilityRepository.save(Vulnerability.builder().name("SQL injection")
                .severity(VulnerabilitySeverity.HIGH).status("Open").assessmentId(assessment.getId()).order(0)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        logs.deleteAll();
    }

    @AfterEach
    void clean() {
        logs.deleteAll();
        // AI providers are shared with other test classes: remove only the ones made here.
        aiProviderRepository.deleteAllById(aiProviderIds);
        aiProviderIds.clear();
        replyTokenRepository.deleteAll();
        notificationRepository.deleteAll();
        inlineImageRepository.deleteAll();
        retestRepository.deleteAll();
        vulnerabilityRepository.deleteAll();
        assessmentRepository.deleteAll();
        workflowRepository.findById(TestWorkflows.SECOND_ID).ifPresent(workflowRepository::delete);
        assessmentTypeRepository.deleteAll();
        applicationRepository.deleteAll();
        subOrganizationRepository.deleteAll();
        organizationRepository.deleteAll();
        apiKeyRepository.deleteAll();
        teamRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
    }

    @Test
    void closingAVulnerability() throws Exception {
        // The status endpoint sets whichever status it is given, so it reads as a status change.
        perform(patch(vulnerabilityPath("/status")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"Closed\"}"));

        assertSummary("admin changed the status of vulnerability \"SQL injection\" on " + CONTEXT + " to Closed");
    }

    @Test
    void completingARetest() throws Exception {
        Retest retest = retestRepository.save(Retest.builder().vulnerabilityId(vulnerability.getId())
                .assessmentId(assessment.getId()).applicationId(assessment.getApplicationId())
                .status("IN_PROGRESS").createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());

        perform(post("/api/v1/retests/" + retest.getId() + "/complete").contentType(MediaType.APPLICATION_JSON)
                .content("{\"result\":\"PASS\"}"));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("retest");
            assertThat(row.getRecordId()).isEqualTo(retest.getId());
            assertThat(row.getSummary())
                    .isEqualTo("admin completed retest for \"SQL injection\" on " + CONTEXT);
        });
    }

    @Test
    void addingACommentOnAVulnerability() throws Exception {
        perform(post(vulnerabilityPath("/comments")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"<p>The client said PLUGH-7 is fine</p>\"}"));

        assertSummary("admin commented on vulnerability \"SQL injection\" on " + CONTEXT);
        assertNowhereInTheLog("PLUGH-7");
    }

    @Test
    void recalculatingSlaDatesSaysItIsOnlyTheOpenOnes() throws Exception {
        // The job recalculates open findings only; closed ones keep the dates they closed with.
        perform(post("/api/v1/config/assessment-workflow/recalculate-sla"));

        assertSummary("admin recalculated the SLA dates of every open vulnerability");
    }

    @Test
    void clearingOneSectionOfTheMentionFeedDoesNotClaimTheWholeList() throws Exception {
        perform(delete("/api/v1/notifications/mentions").param("targetType", "VULNERABILITY"));
        perform(delete("/api/v1/notifications/mentions"));

        assertThat(logs.findAll()).extracting(UserActivityLog::getSummary).containsExactly(
                "admin cleared entries from their mention list",
                "admin cleared entries from their mention list");
    }

    @Test
    void uploadingAnInlineImage() throws Exception {
        byte[] png = "XYZZY-IMAGE-BYTES".getBytes(StandardCharsets.UTF_8);
        perform(multipart("/api/v1/assessments/" + assessment.getId() + "/inline-images")
                .file(new MockMultipartFile("file", "login-page.png", "image/png", png)));

        assertSummary("admin uploaded image \"login-page.png\" on " + CONTEXT);
        assertNowhereInTheLog("XYZZY-IMAGE-BYTES");
    }

    @Test
    void creatingAnApiKey() throws Exception {
        String json = perform(post("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"CI deploy\"}"));
        String key = JsonPath.read(json, "$.data.key");

        assertSummary("admin created API key \"CI deploy\"");
        assertThat(key).isNotBlank();
        assertNowhereInTheLog(key);
        assertNowhereInTheLog(apiKeyRepository.findAll().getFirst().getTokenHash());
    }

    @Test
    void deletingATeam() throws Exception {
        Team team = teamRepository.save(Team.builder().name("Red Team").createdAt(LocalDateTime.now()).build());
        alice.setTeamIds(new ArrayList<>(List.of(team.getId())));
        userRepository.save(alice);

        perform(delete("/api/v1/teams/" + team.getId()));

        assertSummary("admin deleted team \"Red Team\"");
    }

    @Test
    void movingAnAssessmentThroughItsWorkflow() throws Exception {
        TestWorkflows.saveSecondWorkflow(workflowRepository);
        assessment.setWorkflowId(TestWorkflows.SECOND_ID);
        assessment.setStatus("Fieldwork");
        assessmentRepository.save(assessment);

        perform(post("/api/v1/assessments/" + assessment.getId() + "/move-workflow")
                .contentType(MediaType.APPLICATION_JSON).content("{\"workflowId\":\"default\"}"));

        assessmentAfterMove();
        assertSummary("admin moved assessment \"Q4 Pentest\" on Acme Web to workflow \"" + AssessmentWorkflow.DEFAULT_NAME + "\"");
    }

    @Test
    void nestedResourceUsesItsOwnTypeNotTheParents() throws Exception {
        perform(post("/api/v1/organizations/" + organization.getId() + "/sub-organizations")
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"EMEA\"}"));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("sub-organization");
            assertThat(row.getRecordId()).isNotEqualTo(organization.getId());
            assertThat(row.getSummary()).isEqualTo("admin created sub-organization \"EMEA\" on Acme");
        });
    }

    @Test
    void aRecordNamedOnlyByThePathIsLookedUp() throws Exception {
        // Reordering writes the findings, not the assessment the row is about.
        perform(patch("/api/v1/assessments/" + assessment.getId() + "/vulnerabilities/reorder")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"order\":[{\"id\":\"" + vulnerability.getId() + "\",\"order\":3}]}"));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("assessment");
            assertThat(row.getRecordId()).isEqualTo(assessment.getId());
            assertThat(row.getSummary())
                    .isEqualTo("admin reordered the vulnerabilities of assessment \"Q4 Pentest\" on Acme Web");
        });
    }

    @Test
    void assigningAUserNamesThePerson() throws Exception {
        perform(post("/api/v1/organizations/" + organization.getId() + "/users")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"" + alice.getId() + "\",\"accessLevel\":\"WRITE\"}"));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getSummary()).isEqualTo("admin assigned a user to organization \"Acme\"");
            assertThat(row.getChanges()).containsExactly(new FieldChange("User", null, "Alice Smith (Write)"));
        });
    }

    @Test
    void addingAMemberToATeamNamesTheTeamAndThePerson() throws Exception {
        Team team = teamRepository.save(Team.builder().name("Red Team").createdAt(LocalDateTime.now()).build());

        perform(post("/api/v1/teams/" + team.getId() + "/users/" + alice.getId()));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(team.getId());
            assertThat(row.getSummary()).isEqualTo("admin added a member to team \"Red Team\"");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Member", null, "Alice Smith"));
        });
    }

    @Test
    void movingAnApplicationSaysWhereFromAndWhereTo() throws Exception {
        Organization globex = organizationRepository.save(Organization.builder().name("Globex").description("d").build());

        perform(put("/api/v1/applications/" + assessment.getApplicationId() + "/move/" + globex.getId()));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(assessment.getApplicationId());
            assertThat(row.getSummary()).isEqualTo("admin moved application \"Acme Web\" on Globex");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Organization", "Acme", "Globex"));
        });
    }

    @Test
    void makingAnAiProviderTheDefaultIsAboutThatProviderNotTheOneItReplaced() throws Exception {
        // "Alpha" sorts first, so its flag is cleared before "Zulu" is set: the row is still Zulu's.
        AiProviderConfig previous = aiProvider("Alpha Provider", true);
        AiProviderConfig chosen = aiProvider("Zulu Provider", false);

        perform(put("/api/v1/admin/ai-config/" + chosen.getId() + "/default"));

        assertThat(aiProviderRepository.findById(previous.getId()).orElseThrow().isDefaultProvider()).isFalse();
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(chosen.getId());
            assertThat(row.getSummary()).isEqualTo("admin updated AI provider \"Zulu Provider\"");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Default", "No", "Yes"));
        });
    }

    @Test
    void clearingTheDefaultAiProviderIsAnUpdateNotADelete() throws Exception {
        AiProviderConfig provider = aiProvider("Zulu Provider", true);

        perform(delete("/api/v1/admin/ai-config/" + provider.getId() + "/default"));

        assertThat(aiProviderRepository.findById(provider.getId())).isPresent();
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(provider.getId());
            assertThat(row.getSummary()).isEqualTo("admin updated AI provider \"Zulu Provider\"");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Default", "Yes", "No"));
        });
    }

    @Test
    void settingTheDefaultAiProviderItAlreadyHasIsNotActivity() throws Exception {
        AiProviderConfig isDefault = aiProvider("Zulu Provider", true);
        AiProviderConfig notDefault = aiProvider("Alpha Provider", false);

        perform(put("/api/v1/admin/ai-config/" + isDefault.getId() + "/default"));
        perform(delete("/api/v1/admin/ai-config/" + notDefault.getId() + "/default"));

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void bulkSummariesUseTheRecordTypesPlural() {
        assertThat(UserActivityLogService.plural("vulnerability")).isEqualTo("vulnerabilities");
        assertThat(UserActivityLogService.plural("default vulnerability")).isEqualTo("default vulnerabilities");
        assertThat(UserActivityLogService.plural("API key")).isEqualTo("API keys");
        assertThat(UserActivityLogService.plural("sub-organization")).isEqualTo("sub-organizations");
        assertThat(UserActivityLogService.summary(new ActivityEntry(null, "admin", UserActivityLog.Via.WEB, null,
                null, "imported", "assessment", null, null, null, List.of(), null, null, 1, null)))
                .isEqualTo("admin imported 1 assessment");
    }

    @Test
    void aBulkImportStatesTheCountAndKind() throws Exception {
        perform(multipart("/api/v1/applications/import").file(new MockMultipartFile("file", "apps.csv", "text/csv", """
                appId,name,organization,subOrganization,status
                APP-1,Billing,Acme,Payments,PRODUCTION
                APP-2,Ledger,Acme,Payments,TESTING
                """.getBytes(StandardCharsets.UTF_8))));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("application");
            assertThat(row.getRecordId()).isNull();
            assertThat(row.getRecordName()).isNull();
            assertThat(row.getSummary()).isEqualTo("admin imported 2 applications");
        });
    }

    @Test
    void anUnsubscribeLinkThatChangesNothingIsNotActivity() throws Exception {
        mockMvc.perform(post("/api/v1/email/unsubscribe").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"no-such-token\"}"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void unsubscribingFromAnApplicationThreadNamesTheApplicationAndThePerson() throws Exception {
        Application app = applicationRepository.findById(assessment.getApplicationId()).orElseThrow();
        app.setSubscribers(new ArrayList<>(List.of("alice")));
        applicationRepository.save(app);

        unsubscribe(replyToken(MentionTargetType.APPLICATION, app.getId()));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("application");
            assertThat(row.getRecordId()).isEqualTo(app.getId());
            assertThat(row.getSummary()).isEqualTo("anonymous unsubscribed from application \"Acme Web\" on Acme");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Subscriber", "alice", null));
        });
    }

    @Test
    void unsubscribingFromAVulnerabilityThreadSaysItWasAVulnerability() throws Exception {
        vulnerability.setSubscribers(new ArrayList<>(List.of("alice")));
        vulnerabilityRepository.save(vulnerability);

        unsubscribe(replyToken(MentionTargetType.VULNERABILITY, vulnerability.getId()));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("vulnerability");
            assertThat(row.getRecordId()).isEqualTo(vulnerability.getId());
            assertThat(row.getSummary())
                    .isEqualTo("anonymous unsubscribed from vulnerability \"SQL injection\" on " + CONTEXT);
            // The vulnerability's own detail names who left, as it does when a subscriber is removed in the app.
            assertThat(row.getChanges()).containsExactly(new FieldChange("Subscribers", null, "− Alice Smith"));
        });
    }

    @Test
    void anUnsubscribeLinkForAThreadAlreadyLeftIsNotActivity() throws Exception {
        unsubscribe(replyToken(MentionTargetType.VULNERABILITY, vulnerability.getId()));
        unsubscribe(replyToken(MentionTargetType.APPLICATION, assessment.getApplicationId()));

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void anUnsubscribeLinkForAThreadThatIsGoneIsNotActivity() throws Exception {
        unsubscribe(replyToken(MentionTargetType.VULNERABILITY, "no-such-vulnerability"));
        unsubscribe(replyToken(MentionTargetType.APPLICATION, "no-such-application"));

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void movingAnApplicationThatHadNoOrganization() throws Exception {
        Application orphan = applicationRepository.save(Application.builder().name("Orphan").description("d")
                .createdAt(LocalDateTime.now()).build());
        Organization globex = organizationRepository.save(Organization.builder().name("Globex").description("d").build());
        logs.deleteAll();

        perform(put("/api/v1/applications/" + orphan.getId() + "/move/" + globex.getId()));

        assertThat(applicationRepository.findById(orphan.getId()).orElseThrow().getOrganizationId())
                .isEqualTo(globex.getId());
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getSummary()).isEqualTo("admin moved application \"Orphan\" on Globex");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Organization", null, "Globex"));
        });
    }

    @Test
    void systemApiKeysAreToldApartFromPersonalOnes() throws Exception {
        String json = perform(post("/api/v1/api-keys/system").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Nightly sync\",\"permissions\":[]}"));
        String key = JsonPath.read(json, "$.data.key");
        String id = apiKeyRepository.findAll().getFirst().getId();
        perform(put("/api/v1/api-keys/system/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Nightly sync v2\",\"permissions\":[]}"));
        perform(delete("/api/v1/api-keys/system/" + id));

        assertThat(logs.findAll()).extracting(UserActivityLog::getSummary).containsExactlyInAnyOrder(
                "admin created system API key \"Nightly sync\"",
                "admin updated system API key \"Nightly sync v2\"",
                "admin revoked system API key \"Nightly sync v2\"");
        assertNowhereInTheLog(key);
        assertNowhereInTheLog(apiKeyRepository.findAll().getFirst().getTokenHash());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private String replyToken(MentionTargetType type, String targetId) {
        return replyTokenRepository.save(EmailReplyToken.builder().id("tok-" + UUID.randomUUID())
                .targetType(type).targetId(targetId).assessmentId(assessment.getId()).recipientUsername("alice")
                .createdAt(LocalDateTime.now()).expiresAt(LocalDateTime.now().plusDays(1)).build()).getId();
    }

    private void unsubscribe(String replyToken) throws Exception {
        mockMvc.perform(post("/api/v1/email/unsubscribe").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + replyToken + "\"}"))
                .andExpect(status().isOk());
    }

    private void assessmentAfterMove() {
        assertThat(assessmentRepository.findById(assessment.getId()).orElseThrow().getWorkflowId())
                .isEqualTo(AssessmentWorkflow.DEFAULT_ID);
    }

    private String vulnerabilityPath(String suffix) {
        return "/api/v1/assessments/" + assessment.getId() + "/vulnerabilities/" + vulnerability.getId() + suffix;
    }

    private String perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token))
                .andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
    }

    private void assertSummary(String summary) {
        assertThat(logs.findAll()).extracting(UserActivityLog::getSummary).containsExactly(summary);
    }

    private void assertNowhereInTheLog(String text) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM user_activity_log");
        assertThat(rows).isNotEmpty();
        rows.forEach(row -> row.values().forEach(value -> assertThat(String.valueOf(value)).doesNotContain(text)));
    }

    private AiProviderConfig aiProvider(String name, boolean isDefault) {
        AiProviderConfig provider = aiProviderRepository.save(AiProviderConfig.builder().name(name)
                .providerType(AiProviderType.OPENAI).models(new ArrayList<>(List.of("gpt-4o")))
                .defaultModel("gpt-4o").enabled(true).defaultProvider(isDefault)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        aiProviderIds.add(provider.getId());
        logs.deleteAll();
        return provider;
    }

    private User user(String username, String first, String last, Role role) {
        return userRepository.save(User.builder().username(username).firstName(first).lastName(last)
                .email(username + "@test.com").password(passwordEncoder.encode("Correct-Horse-1"))
                .loginOption(LoginOption.NATIVE)
                .roleIds(role == null ? new ArrayList<>() : new ArrayList<>(List.of(role.getId())))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }
}
