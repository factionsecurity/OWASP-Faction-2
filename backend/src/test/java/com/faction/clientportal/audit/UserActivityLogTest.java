package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.PasswordResetToken;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApiKeyRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.PasswordResetTokenRepository;
import com.faction.clientportal.repository.RoleAssumptionLogRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.ApiKeyService;
import com.faction.clientportal.service.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The user activity log: one row per successful change, who made it, its listing, export and purge. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserActivityLogTest extends TestContainersConfig {

    private static final String PASSWORD = "Correct-Horse-1";
    private static final String LOGS = "/api/v1/admin/logs/activity";
    private static final String ORGS = "/api/v1/organizations";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserActivityLogRepository logs;
    @Autowired private UserActivityLogService service;
    @Autowired private UserActivityLogPurgeJob purgeJob;
    @Autowired private ActivityLogInterceptor interceptor;
    @Autowired private LogRetentionService retention;
    @Autowired private LogRetentionConfigRepository retentionConfig;
    @Autowired private UserAccessLogRepository accessLogs;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private ApiKeyRepository apiKeyRepository;
    @Autowired private RoleAssumptionLogRepository roleAssumptionLogRepository;
    @Autowired private ApiKeyService apiKeyService;
    @Autowired private PasswordResetTokenRepository passwordResetTokens;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private User writer;
    private String writerToken;
    private String readerToken;

    @BeforeEach
    void setUp() {
        logs.deleteAll();
        accessLogs.deleteAll();
        retentionConfig.deleteAll();
        roleAssumptionLogRepository.deleteAll();
        apiKeyRepository.deleteAll();
        passwordResetTokens.deleteAll();
        organizationRepository.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        Role orgWriter = roleRepository.save(Role.builder().name("Org Writer").permissions(List.of(
                Permission.ORGANIZATIONS_CREATE_ALL.getPermission(),
                Permission.ORGANIZATIONS_EDIT_ALL.getPermission(),
                Permission.ORGANIZATIONS_READ_ALL.getPermission())).build());
        writer = user("writer", orgWriter);
        writerToken = tokenFor(writer, orgWriter.getPermissions().toArray(String[]::new));
        readerToken = tokenFor(user("reader", null), Permission.AUDIT_LOGS_READ.getPermission());
    }

    // ── capture ──────────────────────────────────────────────────────────────

    @Test
    void aChangeProducesOneRow() throws Exception {
        createOrganization(writerToken, "Acme").andExpect(status().isCreated());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorId()).isEqualTo(writer.getId());
            assertThat(row.getActorUsername()).isEqualTo("writer");
            assertThat(row.getVia()).isEqualTo(UserActivityLog.Via.WEB);
            assertThat(row.getViaName()).isNull();
            assertThat(row.getViewingAs()).isNull();
            assertThat(row.getVerb()).isEqualTo("created");
            assertThat(row.getRecordType()).isEqualTo("organization");
            assertThat(row.getSummary()).isEqualTo("writer created organization \"Acme\"");
            assertThat(row.getIpAddress()).isNotBlank();
            assertThat(row.getCreatedAt()).isCloseTo(LocalDateTime.now(ZoneOffset.UTC),
                    org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MINUTES));
        });
    }

    @Test
    void anUpdateCarriesTheRecordId() throws Exception {
        Organization org = organizationRepository.save(Organization.builder().name("Acme").description("d").build());

        mockMvc.perform(put(ORGS + "/" + org.getId()).header("Authorization", "Bearer " + writerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme Two\"}"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getRecordId()).isEqualTo(org.getId());
            assertThat(row.getVerb()).isEqualTo("updated");
            assertThat(row.getRecordType()).isEqualTo("organization");
        });
    }

    @Test
    void readsProduceNothing() throws Exception {
        mockMvc.perform(get(ORGS).header("Authorization", "Bearer " + writerToken)).andExpect(status().isOk());
        mockMvc.perform(get(LOGS).header("Authorization", "Bearer " + readerToken)).andExpect(status().isOk());

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void aFailedWriteProducesNothing() throws Exception {
        mockMvc.perform(post(ORGS).header("Authorization", "Bearer " + writerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(ORGS + "/no-such-organization").header("Authorization", "Bearer " + writerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
                .andExpect(status().isNotFound());

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void aForbiddenWriteProducesNothing() throws Exception {
        String nobody = tokenFor(user("nobody", null));

        createOrganization(nobody, "Acme").andExpect(status().isForbidden());

        assertThat(logs.findAll()).isEmpty();
        assertThat(organizationRepository.findAll()).isEmpty();
    }

    @Test
    void anExceptionReachingTheInterceptorProducesNothing() throws Exception {
        // An exception no handler resolved arrives in afterCompletion while the status may still read 200.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", ORGS);
        request.setAttribute(ActivityContext.ATTRIBUTE, new ActivityContext("organization", "created", null));
        MockHttpServletResponse response = new MockHttpServletResponse();

        interceptor.afterCompletion(request, response, new Object(), new IllegalStateException("boom"));
        assertThat(logs.findAll()).isEmpty();

        // The same request with no exception is recorded, which shows the exception is what stopped it.
        request.setAttribute(ActivityContext.ATTRIBUTE, new ActivityContext("organization", "created", null));
        interceptor.afterCompletion(request, response, new Object(), null);
        assertThat(logs.findAll()).hasSize(1);
    }

    @Test
    void theActionSurvivesALoggingFailure() throws Exception {
        // A real database failure on the log's own insert, rather than a mock: no shared context is
        // added for this class, and the failure goes through the log's REQUIRES_NEW rollback for real.
        jdbc.execute("ALTER TABLE user_activity_log ADD CONSTRAINT reject_every_row CHECK (false) NOT VALID");
        try {
            createOrganization(writerToken, "Acme")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.name").value("Acme"));
        } finally {
            jdbc.execute("ALTER TABLE user_activity_log DROP CONSTRAINT reject_every_row");
        }

        assertThat(organizationRepository.findAll()).extracting(Organization::getName).containsExactly("Acme");
        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void apiKeyChangesAreAttributedToTheKey() throws Exception {
        String secret = apiKeyService.createUserKey(writer.getId(), "ci-key").secret();

        mockMvc.perform(post(ORGS).header("Authorization", "Bearer " + secret)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme\"}"))
                .andExpect(status().isCreated());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getVia()).isEqualTo(UserActivityLog.Via.API_KEY);
            assertThat(row.getViaName()).isEqualTo("ci-key");
            assertThat(row.getActorId()).isEqualTo(writer.getId());
            assertThat(row.getActorUsername()).isEqualTo("writer");
        });
        // Every column of every row, straight from the table: the key itself is never stored.
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM user_activity_log");
        rows.forEach(row -> row.values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain(secret).doesNotContain("sk_fac_")));
    }

    @Test
    void changesUnderAnAssumedRoleNameTheRealAdmin() throws Exception {
        Role superAdmin = roleRepository.save(Role.builder().name("Super Admin")
                .permissions(List.of("super_admin")).build());
        Role orgMaker = roleRepository.save(Role.builder().name("Org Maker")
                .permissions(List.of(Permission.ORGANIZATIONS_CREATE_ALL.getPermission())).build());
        User admin = user("admin", superAdmin);
        String json = mockMvc.perform(post("/api/v1/auth/assume-role")
                        .header("Authorization", "Bearer " + tokenFor(admin, "super_admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roleId\":\"" + orgMaker.getId() + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String assumed = JsonPath.read(json, "$.token");

        createOrganization(assumed, "Acme").andExpect(status().isCreated());

        // The assumption itself is in the role-change log, not here: the change is the only row.
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorUsername()).isEqualTo("admin");
            assertThat(row.getActorId()).isEqualTo(admin.getId());
            assertThat(row.getViewingAs()).isEqualTo("Org Maker");
            assertThat(row.getRecordType()).isEqualTo("organization");
        });
    }

    @Test
    void signInAndSignOutAreNotActivity() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"writer\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + writerToken))
                .andExpect(status().isOk());

        assertThat(accessLogs.count()).isEqualTo(2);
        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void passwordResetIsActivityWithAnAnonymousActor() throws Exception {
        forgotPassword("writer@test.com").andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorUsername()).isEqualTo("anonymous");
            assertThat(row.getActorId()).isNull();
            assertThat(row.getVerb()).isEqualTo("requested a password reset for");
            assertThat(row.getRecordType()).isEqualTo("user");
            assertThat(row.getRecordId()).isEqualTo(writer.getId());
            assertThat(row.getRecordName()).isEqualTo("writer");
            assertThat(row.getSummary()).isEqualTo("anonymous requested a password reset for user \"writer\"");
        });
    }

    @Test
    void passwordResetForAnUnknownEmailNamesNoTargetAndAnswersTheSame() throws Exception {
        MvcResult known = forgotPassword("writer@test.com").andExpect(status().isOk()).andReturn();
        logs.deleteAll();
        MvcResult unknown = forgotPassword("ghost@nowhere.test").andExpect(status().isOk()).andReturn();

        assertThat(unknown.getResponse().getContentAsString()).isEqualTo(known.getResponse().getContentAsString());
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorUsername()).isEqualTo("anonymous");
            assertThat(row.getRecordType()).isEqualTo("user");
            assertThat(row.getRecordId()).isNull();
            assertThat(row.getRecordName()).isNull();
        });
        jdbc.queryForList("SELECT * FROM user_activity_log").forEach(row -> row.values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain("ghost")));
    }

    @Test
    void resettingAPasswordNamesTheAccountAndStoresNoSecret() throws Exception {
        passwordResetTokens.save(PasswordResetToken.builder().token("reset-token-123").userId(writer.getId())
                .expiresAt(LocalDateTime.now().plusHours(1)).used(false).createdAt(LocalDateTime.now()).build());

        resetPassword("no-such-token", "N3w-Passw0rd-Long!").andExpect(status().isBadRequest());
        assertThat(logs.findAll()).isEmpty();

        resetPassword("reset-token-123", "N3w-Passw0rd-Long!").andExpect(status().isOk());
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorUsername()).isEqualTo("anonymous");
            assertThat(row.getSummary()).isEqualTo("anonymous reset the password of user \"writer\"");
            assertThat(row.getRecordId()).isEqualTo(writer.getId());
        });
        jdbc.queryForList("SELECT * FROM user_activity_log").forEach(row -> row.values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain("reset-token-123").doesNotContain("N3w-Passw0rd")));
    }

    @Test
    void changingRetentionIsLogged() throws Exception {
        String config = tokenFor(user("config", null), Permission.CONFIG_WRITE.getPermission());

        mockMvc.perform(put("/api/v1/admin/logs/retention").header("Authorization", "Bearer " + config)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"days\":365}"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getVerb()).isEqualTo("changed");
            assertThat(row.getRecordType()).isEqualTo("log retention");
            assertThat(row.getSummary()).isEqualTo("config changed log retention");
        });
    }

    // ── the context a handler fills in ──────────────────────────────────────

    @Test
    void theDeclaredTypeWinsThePrimaryRecordOtherwiseTheFirst() {
        ActivityContext context = new ActivityContext("vulnerability", "updated", "v-from-path");
        assertThat(context.recordId()).isEqualTo("v-from-path");

        context.record("assessment", "a1", "Q4 Pentest");
        context.changes(List.of(new FieldChange("Status", "Open", "Testing")));
        assertThat(context.recordType()).isEqualTo("assessment");
        assertThat(context.changes()).hasSize(1);

        context.record("vulnerability", "v1", "SQL injection");
        context.record("application", "app1", "Acme Web");
        context.changes(List.of(new FieldChange("Severity", "High", "Low")));
        context.context("Acme Web / Q4 Pentest");
        context.verb("closed");

        assertThat(context.recordType()).isEqualTo("vulnerability");
        assertThat(context.recordId()).isEqualTo("v1");
        assertThat(context.recordName()).isEqualTo("SQL injection");
        assertThat(context.verb()).isEqualTo("closed");
        assertThat(context.contextLine()).isEqualTo("Acme Web / Q4 Pentest");
        // The assessment's changes went with it; only the primary record's are kept.
        assertThat(context.changes()).containsExactly(new FieldChange("Severity", "High", "Low"));
    }

    @Test
    void writeBuildsTheSummaryAndTruncatesIt() {
        service.write(new ActivityEntry(null, "alice", UserActivityLog.Via.WEB, null, null, "closed",
                "vulnerability", "v1", "SQL injection", "Acme Web / Q4 Pentest",
                List.of(new FieldChange("Status", "Open", "Closed")), "10.0.0.1"));
        service.write(new ActivityEntry(null, "alice", UserActivityLog.Via.WEB, null, null, "updated",
                "notebook page", "n1", "x".repeat(3000), null, List.of(), "10.0.0.1"));

        List<UserActivityLog> rows = logs.findAll();
        assertThat(rows).extracting(UserActivityLog::getSummary).contains(
                "alice closed vulnerability \"SQL injection\" on Acme Web / Q4 Pentest");
        assertThat(rows).filteredOn(r -> "n1".equals(r.getRecordId())).singleElement().satisfies(row -> {
            assertThat(row.getSummary()).hasSize(1000);
            assertThat(row.getRecordName()).hasSize(512);
        });
        assertThat(rows).filteredOn(r -> "v1".equals(r.getRecordId())).singleElement().satisfies(row ->
                assertThat(row.getChanges()).containsExactly(new FieldChange("Status", "Open", "Closed")));
    }

    @Test
    void writeCanSayHowTheChangeWasMade() {
        service.write(new ActivityEntry("u1", "alice@acme.com", UserActivityLog.Via.WEB, null, null, "created",
                "user", "u1", "alice@acme.com", null, List.of(), "10.0.0.1"), "through single sign-on");
        service.write(new ActivityEntry(null, "bob", UserActivityLog.Via.WEB, null, null, "updated",
                "user", "u2", "bob", null, List.of(), "10.0.0.1"), "  ");

        assertThat(logs.findAll()).extracting(UserActivityLog::getSummary).containsExactlyInAnyOrder(
                "alice@acme.com created user \"alice@acme.com\" through single sign-on",
                "bob updated user \"bob\"");
    }

    // ── reading ──────────────────────────────────────────────────────────────

    @Test
    void listFilters() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row("alice", "organization", "alice created organization \"Acme\"", now.minusDays(10)));
        logs.save(row("alice", "vulnerability", "alice closed vulnerability \"SQLi\"", now.minusDays(2)));
        logs.save(row("Bob", "vulnerability", "Bob updated vulnerability \"XSS\"", now.minusDays(2)));
        logs.save(row("alice", "user", "alice deleted user \"carol\"", now));

        mockMvc.perform(get(LOGS).header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4))
                .andExpect(jsonPath("$.data[0].recordType").value("user"))
                .andExpect(jsonPath("$.data[0].username").value("alice"))
                .andExpect(jsonPath("$.data[0].via").value("WEB"))
                .andExpect(jsonPath("$.data[0].summary").value("alice deleted user \"carol\""))
                .andExpect(jsonPath("$.data[3].recordType").value("organization"));

        list("username", "ALI").andExpect(jsonPath("$.data.length()").value(3));
        list("recordType", "vulnerability").andExpect(jsonPath("$.data.length()").value(2));
        list("q", "sqli").andExpect(jsonPath("$.data.length()").value(1));
        list("from", now.minusDays(3).toLocalDate().toString(), "to", now.minusDays(2).toLocalDate().toString())
                .andExpect(jsonPath("$.data.length()").value(2));
        list("username", "alice", "recordType", "vulnerability", "from", now.minusDays(3).toLocalDate().toString())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].changes[0].field").value("Status"));
    }

    @Test
    void aMalformedDateIsRejectedRatherThanIgnored() throws Exception {
        for (String path : List.of(LOGS, LOGS + "/export")) {
            for (String param : List.of("from", "to")) {
                mockMvc.perform(get(path).param(param, "2026-13-45").header("Authorization", "Bearer " + readerToken))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.message").value("'" + param + "' must be a date written yyyy-mm-dd"));
            }
            mockMvc.perform(get(path).param("from", "").header("Authorization", "Bearer " + readerToken))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void listNeedsAuditPermission() throws Exception {
        String token = tokenFor(user("nobody", null));
        for (String path : List.of(LOGS, LOGS + "/record-types", LOGS + "/export")) {
            mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
    }

    @Test
    void recordTypesListsWhatIsPresent() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row("alice", "vulnerability", "s", now));
        logs.save(row("alice", "organization", "s", now));
        logs.save(row("bob", "vulnerability", "s", now));

        mockMvc.perform(get(LOGS + "/record-types").header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0]").value("organization"))
                .andExpect(jsonPath("$.data[1]").value("vulnerability"));
    }

    @Test
    void exportHonoursFilters() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        UserActivityLog flagged = row("=cmd", "vulnerability", "=cmd closed vulnerability \"a,b\"", now);
        flagged.setVia(UserActivityLog.Via.API_KEY);
        flagged.setViaName("ci-key");
        flagged.setViewingAs("Pentester");
        flagged.setChanges(List.of(new FieldChange("Status", "Open", "Closed"),
                new FieldChange("Severity", "High", null)));
        logs.save(flagged);
        logs.save(row("alice", "organization", "alice created organization", now));

        MvcResult result = mockMvc.perform(get(LOGS + "/export").param("recordType", "vulnerability")
                        .header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getContentType()).startsWith("text/csv");
        assertThat(result.getResponse().getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"user-activity-log.csv\"");
        String[] lines = result.getResponse().getContentAsString().split("\r?\n");
        assertThat(lines).hasSize(2);
        assertThat(lines[0]).isEqualTo("When,User,Via,Viewing as,Summary,Changes,IP address");
        assertThat(lines[1])
                .contains(",'=cmd,")
                .contains("API_KEY (ci-key)")
                .contains("Pentester")
                .contains("\"'=cmd closed vulnerability \"\"a,b\"\"\"")
                .contains("Status: Open → Closed; Severity: High → ")
                .endsWith(",10.0.0.1");
    }

    // ── retention ────────────────────────────────────────────────────────────

    @Test
    void purgeRemovesRowsPastRetention() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row("old", "organization", "s", now.minusDays(40)));
        logs.save(row("recent", "organization", "s", now.minusDays(10)));
        retention.setDays(30);

        assertThat(purgeJob.purge()).isEqualTo(1);
        assertThat(logs.findAll()).extracting(UserActivityLog::getActorUsername).containsExactly("recent");

        retention.setDays(5);
        purgeJob.scheduledPurge();
        assertThat(logs.findAll()).isEmpty();
    }

    // ── outside the interceptor (MCP tool calls) ─────────────────────────────

    @Test
    void aStandaloneActionWritesOneRowAsTheSignedInCaller() {
        String result = asCaller(writer, () -> service.runStandalone(seed("create_organization", "created"),
                () -> saveOrganization("Acme").getName()));

        assertThat(result).isEqualTo("Acme");
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getVia()).isEqualTo(UserActivityLog.Via.MCP);
            assertThat(row.getViaName()).isEqualTo("create_organization");
            assertThat(row.getActorId()).isEqualTo(writer.getId());
            assertThat(row.getActorUsername()).isEqualTo("writer");
            assertThat(row.getRecordType()).isEqualTo("organization");
            assertThat(row.getRecordName()).isEqualTo("Acme");
            assertThat(row.getIpAddress()).isEqualTo("10.0.0.9");
            assertThat(row.getSummary()).isEqualTo("writer created organization \"Acme\"");
        });
    }

    @Test
    void aStandaloneActionThatThrowsOrIsSkippedWritesNothing() {
        assertThatThrownBy(() -> asCaller(writer, () -> service.runStandalone(seed("create_organization", "created"),
                () -> {
                    saveOrganization("Acme");
                    throw new IllegalStateException("boom");
                }))).isInstanceOf(IllegalStateException.class).hasMessage("boom");
        asCaller(writer, () -> service.runStandalone(seed("create_organization", "created"), () -> {
            saveOrganization("Globex");
            ActivityContext.current().orElseThrow().skip();
            return null;
        }));

        assertThat(logs.findAll()).isEmpty();
        // The context is gone once the call is over, whichever way it ended.
        assertThat(ActivityContext.current()).isEmpty();
    }

    @Test
    void twoStandaloneActionsInOneRequestAreTwoRowsAndLeaveTheRequestAlone() {
        // An MCP gateway request may carry more than one tool call: each is its own row, and the
        // request's own context, were it logged, sees none of their records.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp");
        ActivityContext requestContext = new ActivityContext("gateway", "created", null);
        request.setAttribute(ActivityContext.ATTRIBUTE, requestContext);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            asCaller(writer, () -> {
                service.runStandalone(seed("create_organization", "created"), () -> saveOrganization("Acme"));
                service.runStandalone(seed("update_organization", "updated"), () -> saveOrganization("Globex"));
                return null;
            });
            assertThat(ActivityContext.current()).containsSame(requestContext);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        assertThat(logs.findAll()).extracting(UserActivityLog::getViaName, UserActivityLog::getRecordName)
                .containsExactlyInAnyOrder(tuple("create_organization", "Acme"), tuple("update_organization", "Globex"));
        assertThat(requestContext.recordName()).isNull();
        assertThat(requestContext.recordType()).isEqualTo("gateway");
    }

    @Test
    void aStandaloneActionCanNameItsActorAndHowItWasMade() {
        // A reply by email arrives on a scheduled thread with no one signed in: the actor is given.
        Authentication actor = new UsernamePasswordAuthenticationToken(writer.getUsername(), null, List.of());
        ActivityEntry seed = new ActivityEntry(null, null, UserActivityLog.Via.WEB, null, null, "created",
                "organization", null, null, null, List.of(), null);

        String result = service.runStandalone(seed, actor, "by email reply", () -> saveOrganization("Acme").getName());

        assertThat(result).isEqualTo("Acme");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getActorId()).isEqualTo(writer.getId());
            assertThat(row.getActorUsername()).isEqualTo("writer");
            assertThat(row.getVia()).isEqualTo(UserActivityLog.Via.WEB);
            assertThat(row.getRecordName()).isEqualTo("Acme");
            assertThat(row.getSummary()).isEqualTo("writer created organization \"Acme\" by email reply");
        });
    }

    @Test
    void aStandaloneActionSurvivesALoggingFailure() {
        jdbc.execute("ALTER TABLE user_activity_log ADD CONSTRAINT reject_every_row CHECK (false) NOT VALID");
        String result;
        try {
            result = asCaller(writer, () -> service.runStandalone(seed("create_organization", "created"),
                    () -> saveOrganization("Acme").getName()));
        } finally {
            jdbc.execute("ALTER TABLE user_activity_log DROP CONSTRAINT reject_every_row");
        }

        assertThat(result).isEqualTo("Acme");
        assertThat(organizationRepository.findAll()).extracting(Organization::getName).containsExactly("Acme");
        assertThat(logs.findAll()).isEmpty();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static ActivityEntry seed(String tool, String verb) {
        return new ActivityEntry(null, null, UserActivityLog.Via.MCP, tool, null, verb, "organization", null,
                null, null, List.of(), "10.0.0.9", null, null, null);
    }

    private Organization saveOrganization(String name) {
        return organizationRepository.save(Organization.builder().name(name).description("d").build());
    }

    /** Runs {@code body} signed in as {@code user}, as an MCP tool call is. */
    private static <T> T asCaller(User user, Supplier<T> body) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(user.getUsername(), null, List.of()));
        SecurityContextHolder.setContext(scoped);
        try {
            return body.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private ResultActions createOrganization(String token, String name) throws Exception {
        return mockMvc.perform(post(ORGS).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + name + "\"}"));
    }

    private ResultActions forgotPassword(String email) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}"));
    }

    private ResultActions resetPassword(String token, String newPassword) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + newPassword + "\"}"));
    }

    private ResultActions list(String... params) throws Exception {
        var request = get(LOGS).header("Authorization", "Bearer " + readerToken);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request).andExpect(status().isOk());
    }

    private UserActivityLog row(String username, String recordType, String summary, LocalDateTime at) {
        return UserActivityLog.builder().createdAt(at).actorUsername(username).via(UserActivityLog.Via.WEB)
                .verb("updated").recordType(recordType).recordId("r1").summary(summary)
                .changes(new ArrayList<>(List.of(new FieldChange("Status", "Open", "Closed"))))
                .ipAddress("10.0.0.1").build();
    }

    private User user(String username, Role role) {
        return userRepository.save(User.builder()
                .username(username).firstName("T").lastName("U").email(username + "@test.com")
                .password(passwordEncoder.encode(PASSWORD)).loginOption(LoginOption.NATIVE)
                .roleIds(role == null ? new ArrayList<>() : new ArrayList<>(List.of(role.getId())))
                .isInternal(true).createdAt(LocalDateTime.now()).failedLoginAttempts(0).build());
    }

    private String tokenFor(User user, String... authorities) {
        return jwtService.generateToken(user.getUsername(),
                Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }
}
