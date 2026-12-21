package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.PasswordPolicy;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.NotificationRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.PasswordPolicyRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.LocalDateTime;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What an activity row says about the record it changed: its name, where it sits, and each field's
 * value before and after — filled in by the Hibernate listener without the services that write
 * those records knowing anything about it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActivityDetailTest extends TestContainersConfig {

    private static final String CONTEXT = "Acme Web / Q4 Pentest";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserActivityLogRepository logs;
    @Autowired private UserActivityLogService activityLog;
    @Autowired private LogRetentionConfigRepository retentionConfig;
    @Autowired private PasswordPolicyRepository passwordPolicies;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentTypeRepository assessmentTypeRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private ActivityDescriptorRegistry registry;
    @Autowired private EntityManager entityManager;
    @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping handlerMapping;

    private String token;
    private User alice;
    private User bob;
    private Assessment assessment;

    @BeforeEach
    void setUp() {
        logs.deleteAll();
        notificationRepository.deleteAll();
        vulnerabilityRepository.deleteAll();
        assessmentRepository.deleteAll();
        assessmentTypeRepository.deleteAll();
        applicationRepository.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        retentionConfig.deleteAll();
        passwordPolicies.deleteAll();

        Role admin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(new ArrayList<>(List.of("super_admin"))).build());
        User adminUser = user("admin", "Ada", "Admin", admin);
        token = jwtService.generateToken(adminUser.getUsername(), List.of(new SimpleGrantedAuthority("super_admin")));
        alice = user("alice", "Alice", "Smith", null);
        bob = user("bob", "Bob", "Builder", null);

        Organization org = organizationRepository.save(Organization.builder().name("Acme").description("d").build());
        Application app = applicationRepository.save(Application.builder().name("Acme Web").description("d")
                .organizationId(org.getId()).createdAt(LocalDateTime.now()).build());
        AssessmentType type = assessmentTypeRepository.save(AssessmentType.builder().name("Pentest")
                .description("d").createdAt(LocalDateTime.now()).build());
        assessment = assessmentRepository.save(Assessment.builder().name("Q4 Pentest")
                .applicationId(app.getId()).assessmentTypeId(type.getId()).organizationId(org.getId())
                .fieldDefinitions(new ArrayList<>()).fieldValues(new HashMap<>()).status("Testing")
                .assessorIds(new ArrayList<>(List.of(alice.getId()))).createdAt(LocalDateTime.now()).build());
    }

    @AfterEach
    void restoreSettings() {
        // A stricter policy left behind would reject the passwords other test classes set.
        passwordPolicies.deleteAll();
        retentionConfig.deleteAll();
    }

    @Test
    void vulnerabilityUpdateShowsShortFields() throws Exception {
        Vulnerability vuln = vulnerability("SQL injection in login", VulnerabilitySeverity.HIGH, "Open");

        patchVulnerability(vuln, "", Map.of("severity", "CRITICAL")).andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("vulnerability");
            assertThat(row.getRecordId()).isEqualTo(vuln.getId());
            assertThat(row.getRecordName()).isEqualTo("SQL injection in login");
            assertThat(row.getContext()).isEqualTo(CONTEXT);
            assertThat(row.getChanges()).contains(new FieldChange("Severity", "High", "Critical"));
            assertThat(row.getSummary())
                    .isEqualTo("admin updated vulnerability \"SQL injection in login\" on " + CONTEXT);
        });

        logs.deleteAll();
        patchVulnerability(vuln, "/status", Map.of("status", "Closed")).andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordName()).isEqualTo("SQL injection in login");
            assertThat(row.getChanges()).contains(new FieldChange("Status", "Open", "Closed"));
        });
    }

    @Test
    void longTextShowsOnlyThatItChanged() throws Exception {
        Vulnerability vuln = vulnerability("Stored XSS", VulnerabilitySeverity.MEDIUM, "None");
        vuln.setDescription("<p>The original XYZZY-OLD write-up</p>");
        vulnerabilityRepository.save(vuln);

        patchVulnerability(vuln, "", Map.of("description", "<p>Client secret finding XYZZY-NEW</p>"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getChanges()).containsExactly(new FieldChange("Description", null, null)));
        assertNowhereInTheLog("XYZZY");
    }

    @Test
    void remediationPlanIsLongTextSoItsWordsStayOutOfTheLog() throws Exception {
        Vulnerability vuln = vulnerability("Weak TLS", VulnerabilitySeverity.MEDIUM, "None");
        vuln.setOpenedAt(LocalDateTime.now());
        vuln.setRemediationPlan("Rotate keys XYZZY-OLD");
        vulnerabilityRepository.save(vuln);

        patchVulnerability(vuln, "/remediation-plan", Map.of("remediationPlan", "Rotate keys XYZZY-NEW"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getChanges()).containsExactly(new FieldChange("Remediation plan", null, null)));
        assertNowhereInTheLog("XYZZY");
    }

    @Test
    void assessmentCollectionsShowAddsAndRemoves() throws Exception {
        putAssessment(Map.of("assessorIds", List.of(bob.getId()))).andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("assessment");
            assertThat(row.getRecordName()).isEqualTo("Q4 Pentest");
            assertThat(row.getContext()).isEqualTo("Acme Web");
            assertThat(row.getChanges()).contains(new FieldChange("Assessors", null, "+ Bob Builder, − Alice Smith"));
        });
    }

    @Test
    void rolePermissionChangesAreListed() {
        // Editing a role is a paid-edition endpoint; the listener is the same in both, so the change
        // is made inside a logged request directly.
        Role role = roleRepository.save(Role.builder().name("Pentester")
                .permissions(new ArrayList<>(List.of("assessments:read:all", "vulnerabilities:edit:all"))).build());

        inLoggedRequest("role", "updated", role.getId(), () -> {
            role.setPermissions(new ArrayList<>(List.of("vulnerabilities:edit:all", "retests:edit:all")));
            roleRepository.save(role);
        });

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordName()).isEqualTo("Pentester");
            assertThat(row.getChanges()).containsExactly(
                    new FieldChange("Permissions", null, "+ retests:edit:all, − assessments:read:all"));
        });
    }

    @Test
    void userUpdateShowsFields() throws Exception {
        Map<String, Object> body = userBody(alice);
        body.put("email", "alice.smith@acme.test");
        body.put("disabled", true);

        mockMvc.perform(put("/api/v1/users/" + alice.getId()).header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("user");
            assertThat(row.getRecordId()).isEqualTo(alice.getId());
            assertThat(row.getRecordName()).isEqualTo("alice");
            assertThat(row.getChanges()).containsExactlyInAnyOrder(
                    new FieldChange("Email", "alice@test.com", "alice.smith@acme.test"),
                    new FieldChange("Status", "Active", "Disabled"));
        });
    }

    @Test
    void settingsUpdateShowsFields() throws Exception {
        passwordPolicies.save(PasswordPolicy.builder().id("singleton").build());
        PasswordPolicy stricter = PasswordPolicy.builder().id("singleton").minimumLength(14).build();

        mockMvc.perform(put("/api/v1/config/password-policy").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(stricter)))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("password policy");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Minimum length", "12", "14"));
        });

        // Never set before: the change is from the default the install was running on.
        logs.deleteAll();
        mockMvc.perform(put("/api/v1/admin/logs/retention").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"days\":365}"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("log retention");
            assertThat(row.getSummary()).isEqualTo("admin changed log retention");
            assertThat(row.getChanges()).containsExactly(new FieldChange("Keep logs for", "30", "365"));
        });
    }

    @Test
    void aSaveWithNoEditsStillLogsOneRowWithNoChanges() throws Exception {
        Vulnerability vuln = vulnerability("Weak TLS", VulnerabilitySeverity.LOW, "None");

        patchVulnerability(vuln, "", Map.of()).andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(vuln.getId());
            assertThat(row.getRecordName()).isEqualTo("Weak TLS");
            assertThat(row.getChanges()).isEmpty();
        });
    }

    @Test
    void createReportsTheNewRecordsIdAndName() throws Exception {
        String json = mockMvc.perform(post("/api/v1/assessments/" + assessment.getId() + "/vulnerabilities")
                        .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Open redirect\",\"severity\":\"LOW\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(json, "$.data.id");

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getVerb()).isEqualTo("created");
            assertThat(row.getRecordType()).isEqualTo("vulnerability");
            assertThat(row.getRecordId()).isEqualTo(id);
            assertThat(row.getRecordName()).isEqualTo("Open redirect");
            assertThat(row.getContext()).isEqualTo(CONTEXT);
        });
    }

    @Test
    void oneActionOneRowEvenWhenManyRowsAreWritten() throws Exception {
        Vulnerability first = vulnerability("Finding one", VulnerabilitySeverity.HIGH, "None");
        Vulnerability second = vulnerability("Finding two", VulnerabilitySeverity.LOW, "None");

        // Completing the assessment opens every finding in it: three described records written.
        putAssessment(Map.of("status", "Completed")).andExpect(status().isOk());
        assertThat(vulnerabilityRepository.findById(first.getId()).orElseThrow().getStatus()).isEqualTo("Open");
        assertThat(vulnerabilityRepository.findById(second.getId()).orElseThrow().getStatus()).isEqualTo("Open");

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("assessment");
            assertThat(row.getRecordId()).isEqualTo(assessment.getId());
            assertThat(row.getRecordName()).isEqualTo("Q4 Pentest");
            assertThat(row.getChanges()).contains(new FieldChange("Status", "Testing", "Completed"));
            // The findings' own changes are not merged into the assessment's row.
            assertThat(row.getChanges()).extracting(FieldChange::field).doesNotContain("Opened");
            assertThat(row.getChanges()).doesNotContain(new FieldChange("Status", "None", "Open"));
        });
    }

    @Test
    void deleteKeepsTheNameItHad() throws Exception {
        Vulnerability vuln = vulnerability("Outdated jQuery", VulnerabilitySeverity.LOW, "None");

        mockMvc.perform(delete("/api/v1/assessments/" + assessment.getId() + "/vulnerabilities/" + vuln.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getVerb()).isEqualTo("deleted");
            assertThat(row.getRecordId()).isEqualTo(vuln.getId());
            assertThat(row.getRecordName()).isEqualTo("Outdated jQuery");
            assertThat(row.getSummary()).isEqualTo("admin deleted vulnerability \"Outdated jQuery\" on " + CONTEXT);
        });

        // A record removed outright, not soft-deleted: the name comes from what was deleted.
        logs.deleteAll();
        Role role = roleRepository.save(Role.builder().name("Short-lived").permissions(new ArrayList<>()).build());
        inLoggedRequest("role", "deleted", role.getId(), () -> roleRepository.deleteById(role.getId()));

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(role.getId());
            assertThat(row.getRecordName()).isEqualTo("Short-lived");
        });
    }

    @Test
    void changesOutsideALoggedRequestAreIgnored() {
        Vulnerability vuln = vulnerability("Background job", VulnerabilitySeverity.LOW, "None");
        vuln.setSeverity(VulnerabilitySeverity.HIGH);
        vulnerabilityRepository.save(vuln);

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void sideEffectsOnOtherRecordsNeverBecomeTheSubject() {
        // A handler whose path names its record: the members of a deleted team are a side effect.
        inLoggedRequest("team", "deleted", "team-1", () -> {
            alice.setTeamIds(new ArrayList<>(List.of("team-2")));
            userRepository.save(alice);
        });
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("team");
            assertThat(row.getRecordId()).isEqualTo("team-1");
            assertThat(row.getRecordName()).isNull();
            assertThat(row.getChanges()).isEmpty();
        });

        // A write of nothing but bookkeeping (a sign-in stamp) names nothing.
        logs.deleteAll();
        inLoggedRequest("organization", "created", null, () -> {
            bob.setLastLogin(LocalDateTime.now());
            bob.setFailedLoginAttempts(3);
            userRepository.save(bob);
        });
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("organization");
            assertThat(row.getRecordName()).isNull();
        });

        // A setting written outside its own screen (the defaults row created on first read) is not
        // the change being logged.
        logs.deleteAll();
        inLoggedRequest("organization", "created", null, () ->
                passwordPolicies.save(PasswordPolicy.builder().id("singleton").minimumLength(20).build()));
        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getRecordType()).isEqualTo("organization"));
    }

    @Test
    void whatGoesIntoChangesIsCapped() {
        ActivityRecordDescriptor<Role> descriptor = ActivityRecordDescriptor.of(Role.class, "role")
                .field("name", "Name").collection("permissions", "Permissions").build();
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) many.add("permission:number:" + i);

        List<FieldChange> changes = descriptor.diff(new String[] {"name", "permissions"},
                        new Object[] {"x".repeat(500), List.of()}, new Object[] {"y", many})
                .stream().map(java.util.function.Supplier::get).toList();

        assertThat(changes.get(0).before()).hasSize(200).endsWith("…");
        assertThat(changes.get(1).after()).hasSizeLessThanOrEqualTo(1000)
                .startsWith("+ permission:number:0, + permission:number:1")
                .matches(".*, … \\(\\+\\d+ more\\)$");
        int shown = changes.get(1).after().split(", \\+ ").length;
        assertThat(changes.get(1).after()).endsWith("… (+" + (300 - shown) + " more)");

        List<FieldChange> sixty = new ArrayList<>();
        for (int i = 0; i < 60; i++) sixty.add(new FieldChange("Field " + i, "a", "b"));
        List<FieldChange> capped = UserActivityLogService.capped(sixty);
        assertThat(capped).hasSize(51);
        assertThat(capped.get(50)).isEqualTo(new FieldChange("… and 10 more fields", null, null));

        assertThat(UserActivityLogService.capped(sixty.subList(0, 51)).get(50))
                .isEqualTo(new FieldChange("… and 1 more field", null, null));
    }

    @Test
    void aReorderedCollectionIsNotAChange() {
        ActivityRecordDescriptor<Role> descriptor = ActivityRecordDescriptor.of(Role.class, "role")
                .collection("permissions", "Permissions").build();

        assertThat(descriptor.diff(new String[] {"permissions"},
                new Object[] {List.of("a", "b")}, new Object[] {List.of("b", "a")})).isEmpty();

        // Nor is it a change that can make the role the subject of another handler's row.
        Role role = roleRepository.save(Role.builder().name("Pentester")
                .permissions(new ArrayList<>(List.of("assessments:read:all", "vulnerabilities:edit:all"))).build());
        inLoggedRequest("organization", "created", null, () -> {
            role.setPermissions(new ArrayList<>(List.of("vulnerabilities:edit:all", "assessments:read:all")));
            roleRepository.save(role);
        });
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordType()).isEqualTo("organization");
            assertThat(row.getRecordName()).isNull();
            assertThat(row.getChanges()).isEmpty();
        });
    }

    @Test
    void collectionItemsAreNamedOnlyUntilTheCapIsReached() {
        AtomicInteger lookups = new AtomicInteger();
        ActivityRecordDescriptor<Role> descriptor = ActivityRecordDescriptor.of(Role.class, "role")
                .collection("permissions", "Permissions", (String permission) -> {
                    lookups.incrementAndGet();
                    return permission;
                }).build();
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) many.add("permission:number:" + i);

        FieldChange change = descriptor.diff(new String[] {"permissions"}, new Object[] {List.of()},
                new Object[] {many}).getFirst().get();

        int shown = change.after().split(", \\+ ").length;
        assertThat(change.after()).hasSizeLessThanOrEqualTo(1000).endsWith("… (+" + (300 - shown) + " more)");
        assertThat(lookups.get()).isLessThanOrEqualTo(shown + 1);
    }

    @Test
    void lateDetailIsWorkedOutOnce() {
        AtomicInteger changeLookups = new AtomicInteger();
        AtomicInteger contextLookups = new AtomicInteger();
        ActivityContext context = new ActivityContext("role", "updated", "r1");
        context.record("role", "r1", "Pentester");
        context.changesLater(List.of(() -> {
            changeLookups.incrementAndGet();
            return new FieldChange("Name", "a", "b");
        }));
        context.contextLater(() -> {
            contextLookups.incrementAndGet();
            return "Somewhere";
        });

        assertThat(context.changes()).containsExactly(new FieldChange("Name", "a", "b"));
        assertThat(context.changes()).containsExactly(new FieldChange("Name", "a", "b"));
        assertThat(context.contextLine()).isEqualTo("Somewhere");
        assertThat(context.contextLine()).isEqualTo("Somewhere");
        assertThat(changeLookups).hasValue(1);
        assertThat(contextLookups).hasValue(1);
    }

    @Test
    void aRecordThatCannotBeNamedLosesItsNameNotItsRow() {
        Role role = roleRepository.save(Role.builder().name("Pentester").permissions(new ArrayList<>()).build());
        ActivityRecordDescriptor<Role> unnameable = ActivityRecordDescriptor.of(Role.class, "role")
                .name(r -> { throw new IllegalStateException("cannot name"); })
                .build();
        ActivityRecordLookup lookup = new ActivityRecordLookup(
                new ActivityDescriptorRegistry(List.of(unnameable)), entityManager);
        ActivityContext context = new ActivityContext("role", "updated", role.getId());

        lookup.nameFromId(context);

        assertThat(context.recordType()).isEqualTo("role");
        assertThat(context.recordId()).isEqualTo(role.getId());
        assertThat(context.recordName()).isNull();
        assertThat(UserActivityLogService.summary(new ActivityEntry(null, "admin", UserActivityLog.Via.WEB, null,
                null, context.verb(), context.recordType(), context.recordId(), context.recordName(), null,
                context.changes(), null, null, null, null))).isEqualTo("admin updated role");
    }

    /**
     * The write handlers known to edit a setting, and the record type each must declare. A setting is
     * described only in a request to a handler declaring its type.
     *
     * <p>What this catches: a listed handler that declares another type, or none; a setting type no
     * listed handler declares; a listed type no descriptor has; and an unlisted handler declaring a
     * setting's type. What it cannot catch: an unlisted handler that writes a setting while declaring
     * some other type — nothing here knows which handlers write settings. That is caught from the
     * setting's side by {@link SettingsActivityRoundTripTest}, which edits every described setting
     * through its endpoint and checks the row; this list still covers the handlers that test does not
     * drive (creating, deleting and archiving workflows and AI providers). Core's only: the paid
     * edition's handlers and settings, which run this suite too, keep their own list.
     */
    private static final Map<String, String> SETTINGS_HANDLERS = Map.ofEntries(
            Map.entry("PasswordPolicyController#updatePolicy", "password policy"),
            Map.entry("AuditLogController#setRetention", "log retention"),
            Map.entry("TerminologyConfigController#updateConfig", "terminology settings"),
            Map.entry("RegionConfigController#updateRegions", "region settings"),
            Map.entry("ApplicationIdConfigController#updateConfig", "application ID settings"),
            Map.entry("VulnerabilityIdConfigController#updateConfig", "vulnerability ID settings"),
            Map.entry("OrganizationDashboardController#updateConfig", "organizational dashboard settings"),
            Map.entry("EmailConfigController#updateConfig", "email settings"),
            Map.entry("EmailNotificationConfigController#updateConfig", "email notification settings"),
            Map.entry("AiProviderConfigController#updateWebSearchConfig", "web search settings"),
            Map.entry("AiProviderConfigController#updateAnonymizationConfig", "AI anonymization settings"),
            Map.entry("AiProviderConfigController#createProvider", "AI provider"),
            Map.entry("AiProviderConfigController#updateProvider", "AI provider"),
            Map.entry("AiProviderConfigController#deleteProvider", "AI provider"),
            Map.entry("AiProviderConfigController#makeDefault", "AI provider"),
            Map.entry("AiProviderConfigController#clearDefault", "AI provider"),
            Map.entry("EntityFieldConfigController#updateFieldConfig", "custom field settings"),
            Map.entry("AssessmentWorkflowConfigController#updateConfig", "workflow"),
            Map.entry("WorkflowController#create", "workflow"),
            Map.entry("WorkflowController#update", "workflow"),
            Map.entry("WorkflowController#delete", "workflow"),
            Map.entry("WorkflowController#archive", "workflow"),
            Map.entry("WorkflowController#unarchive", "workflow"));

    @Test
    void everySettingsRecordTypeIsDeclaredByAHandler() {
        Map<String, String> declaredBy = new HashMap<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            boolean logged = info.getMethodsCondition().getMethods().stream()
                    .anyMatch(method -> ActivityLogInterceptor.logs(method.name(), handler));
            if (logged && core(handler.getBeanType())) {
                declaredBy.put(handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName(),
                        ActivityLogInterceptor.declaredType(handler));
            }
        });
        Set<String> settingsTypes = registry.all().stream()
                .filter(descriptor -> descriptor.onlyWhenDeclared() && core(descriptor.entityType()))
                .map(ActivityRecordDescriptor::recordType).collect(Collectors.toSet());

        // Each handler that edits a setting declares that setting's type...
        SETTINGS_HANDLERS.forEach((handler, type) -> {
            assertThat(declaredBy).as(handler).containsEntry(handler, type);
            assertThat(settingsTypes).as("%s declares a type no setting is described by", handler).contains(type);
        });
        // ...every setting is edited by one of them...
        assertThat(SETTINGS_HANDLERS.values()).containsAll(settingsTypes);
        // ...and no other handler claims a setting's type.
        declaredBy.forEach((handler, type) -> {
            if (settingsTypes.contains(type)) {
                assertThat(SETTINGS_HANDLERS).as("%s declares the setting type \"%s\"", handler, type)
                        .containsKey(handler);
            }
        });
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static boolean core(Class<?> type) {
        return CoreClasses.contains(type);
    }

    /**
     * Runs {@code action} as the body of a logged request, then records it as the interceptor would.
     */
    private void inLoggedRequest(String declaredType, String verb, String pathId, Runnable action) {
        ActivityContext context = new ActivityContext(declaredType, verb, pathId);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(ActivityContext.ATTRIBUTE, context);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            action.run();
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        activityLog.record(context, new UsernamePasswordAuthenticationToken("admin", null,
                List.of(new SimpleGrantedAuthority("super_admin"))), UserActivityLog.Via.WEB, null, "10.0.0.1");
    }

    private void assertNowhereInTheLog(String text) {
        jdbc.queryForList("SELECT * FROM user_activity_log").forEach(row -> row.values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain(text)));
    }

    private ResultActions patchVulnerability(Vulnerability vuln, String suffix, Map<String, ?> body) throws Exception {
        return mockMvc.perform(patch("/api/v1/assessments/" + assessment.getId() + "/vulnerabilities/"
                        + vuln.getId() + suffix)
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions putAssessment(Map<String, ?> body) throws Exception {
        return mockMvc.perform(put("/api/v1/assessments/" + assessment.getId())
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private Vulnerability vulnerability(String name, VulnerabilitySeverity severity, String status) {
        return vulnerabilityRepository.save(Vulnerability.builder().name(name).severity(severity).status(status)
                .assessmentId(assessment.getId()).order(0).createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now()).build());
    }

    private Map<String, Object> userBody(User user) {
        Map<String, Object> body = new HashMap<>();
        body.put("username", user.getUsername());
        body.put("email", user.getEmail());
        body.put("firstName", user.getFirstName());
        body.put("lastName", user.getLastName());
        body.put("loginOption", "NATIVE");
        body.put("roleIds", user.getRoleIds());
        body.put("teamIds", List.of());
        body.put("isInternal", true);
        return body;
    }

    private User user(String username, String first, String last, Role role) {
        return userRepository.save(User.builder().username(username).firstName(first).lastName(last)
                .email(username + "@test.com").password(passwordEncoder.encode("Correct-Horse-1"))
                .loginOption(LoginOption.NATIVE)
                .roleIds(role == null ? new ArrayList<>() : new ArrayList<>(List.of(role.getId())))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }
}
