package com.faction.clientportal.audit;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.service.JwtService;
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
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The user access log: every sign-in, failed sign-in and sign-out, its listing, export and purge. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserAccessLogTest extends TestContainersConfig {

    private static final String PASSWORD = "Correct-Horse-1";
    private static final String LOGS = "/api/v1/admin/logs/access";

    @Autowired private MockMvc mockMvc;
    @Autowired private UserAccessLogRepository logs;
    @Autowired private UserAccessLogPurgeJob purgeJob;
    @Autowired private LogRetentionService retention;
    @Autowired private LogRetentionConfigRepository retentionConfig;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private User alice;
    private String readerToken;

    @BeforeEach
    void setUp() {
        logs.deleteAll();
        retentionConfig.deleteAll();
        userRepository.deleteAll();
        roleRepository.deleteAll();
        alice = user("alice", null, null);
        readerToken = tokenFor(user("reader", null, null), Permission.AUDIT_LOGS_READ.getPermission());
    }

    @Test
    void successfulSignInIsRecorded() throws Exception {
        login("alice", PASSWORD).andExpect(status().isOk());

        List<UserAccessLog> rows = logs.findAll();
        assertThat(rows).hasSize(1);
        UserAccessLog row = rows.get(0);
        assertThat(row.getEvent()).isEqualTo(UserAccessLog.Event.SIGN_IN);
        assertThat(row.getMethod()).isEqualTo(UserAccessLog.Method.PASSWORD);
        assertThat(row.getUserId()).isEqualTo(alice.getId());
        assertThat(row.getUsername()).isEqualTo("alice");
        assertThat(row.getIpAddress()).isNotBlank();
        assertThat(row.getUserAgent()).isEqualTo("JUnit-Agent/1.0");
        assertThat(row.getFailureReason()).isNull();
        assertThat(row.getCreatedAt()).isCloseTo(LocalDateTime.now(ZoneOffset.UTC),
                org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MINUTES));
    }

    @Test
    void wrongPasswordIsRecorded() throws Exception {
        login("alice", "nope").andExpect(status().isUnauthorized());

        List<UserAccessLog> rows = logs.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getEvent()).isEqualTo(UserAccessLog.Event.SIGN_IN_FAILED);
        assertThat(rows.get(0).getFailureReason()).isEqualTo(UserAccessLog.FailureReason.BAD_CREDENTIALS);
        assertThat(rows.get(0).getUserId()).isEqualTo(alice.getId());
    }

    @Test
    void unknownUsernameIsRecordedWithoutRevealingIt() throws Exception {
        MvcResult wrong = login("alice", "nope").andExpect(status().isUnauthorized()).andReturn();
        MvcResult unknown = login("ghost", "nope").andExpect(status().isUnauthorized()).andReturn();

        assertThat(unknown.getResponse().getStatus()).isEqualTo(wrong.getResponse().getStatus());
        assertThat(body(unknown)).isEqualTo(body(wrong));

        UserAccessLog row = logs.findAll().stream()
                .filter(r -> r.getUserId() == null).findFirst().orElseThrow();
        // It may be a password typed in the wrong box: only the ends are kept.
        assertThat(row.getUsername()).isEqualTo("g...t");
        assertThat(row.getEvent()).isEqualTo(UserAccessLog.Event.SIGN_IN_FAILED);
        assertThat(row.getFailureReason()).isEqualTo(UserAccessLog.FailureReason.BAD_CREDENTIALS);
        assertThat(row.getUserId()).isNull();
    }

    @Test
    void disabledAccountIsRecorded() throws Exception {
        user("dora", LocalDateTime.now().minusDays(1), null);

        login("dora", PASSWORD).andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getFailureReason()).isEqualTo(UserAccessLog.FailureReason.ACCOUNT_DISABLED);
            assertThat(row.getUserId()).isNotNull();
        });
    }

    @Test
    void lockedAccountIsRecorded() throws Exception {
        user("lena", null, LocalDateTime.now().plusHours(1));

        login("lena", PASSWORD).andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getFailureReason()).isEqualTo(UserAccessLog.FailureReason.ACCOUNT_LOCKED));
    }

    @Test
    void signOutIsRecorded() throws Exception {
        String token = tokenFor(alice);

        mockMvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + token)
                        .header("User-Agent", "JUnit-Agent/1.0"))
                .andExpect(status().isOk());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getEvent()).isEqualTo(UserAccessLog.Event.SIGN_OUT);
            assertThat(row.getUserId()).isEqualTo(alice.getId());
            assertThat(row.getUsername()).isEqualTo("alice");
            assertThat(row.getMethod()).isNull();
        });

        logs.deleteAll();
        mockMvc.perform(post("/api/v1/auth/logout")).andExpect(status().isOk());
        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void aPasswordTypedAsTheUsernameIsNotReadableInTheLog() throws Exception {
        login("Tr0ub4dor&3xyz", "whatever").andExpect(status().isUnauthorized());

        List<java.util.Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM user_access_log");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("username")).isEqualTo("T...z");
        rows.get(0).values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain("r0ub4dor"));
    }

    @Test
    void aFailedSignInToARealAccountIsShortenedTooButKeepsTheAccountId() throws Exception {
        login("alice", "nope").andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getUsername()).isEqualTo("a...e");
            assertThat(row.getUserId()).isEqualTo(alice.getId());
        });
    }

    @Test
    void veryShortUnknownNamesAreHiddenEntirely() {
        assertThat(UserAccessLogService.masked("ab")).isEqualTo("...");
        assertThat(UserAccessLogService.masked("a")).isEqualTo("...");
        assertThat(UserAccessLogService.masked("abc")).isEqualTo("a...c");
        assertThat(UserAccessLogService.masked(null)).isNull();
    }

    @Test
    void theAddressComesFromTheConfiguredHeader() throws Exception {
        // X-Real-IP is the default: the bundled nginx sets it to whoever connected to it.
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-Real-IP", "203.0.113.7")
                .header("X-Forwarded-For", "198.51.100.1")
                .header("CF-Connecting-IP", "198.51.100.2")
                .content("{\"username\":\"alice\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement()
                .satisfies(row -> assertThat(row.getIpAddress()).isEqualTo("203.0.113.7"));
    }

    @Test
    void withoutTheHeaderTheAddressIsTheConnectionsOwn() throws Exception {
        login("alice", "nope").andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement()
                .satisfies(row -> assertThat(row.getIpAddress()).isEqualTo("127.0.0.1"));
    }

    @Test
    void headersAreReadInTheOrderConfigured() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "203.0.113.7, 10.0.0.2");
        request.addHeader("CF-Connecting-IP", "198.51.100.9");

        assertThat(ClientInfo.from(request, List.of("CF-Connecting-IP", "X-Forwarded-For")).ipAddress())
                .isEqualTo("198.51.100.9");
        assertThat(ClientInfo.from(request, List.of("X-Forwarded-For")).ipAddress()).isEqualTo("203.0.113.7");
        assertThat(ClientInfo.from(request, List.of("X-Real-IP", "X-Forwarded-For")).ipAddress())
                .isEqualTo("203.0.113.7");
        assertThat(ClientInfo.from(request, List.of()).ipAddress()).isEqualTo("10.0.0.9");
    }

    @Test
    void aHeaderThatIsNotAnAddressIsSkipped() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("CF-Connecting-IP", "<script>alert(1)</script>");
        request.addHeader("X-Forwarded-For", "unknown, 10.0.0.2");

        assertThat(ClientInfo.from(request, List.of("CF-Connecting-IP", "X-Forwarded-For")).ipAddress())
                .isEqualTo("10.0.0.9");
        assertThat(ClientInfo.firstAddress("")).isNull();
        assertThat(ClientInfo.firstAddress(null)).isNull();
        assertThat(ClientInfo.firstAddress("2001:db8::1")).isEqualTo("2001:db8::1");
        assertThat(ClientInfo.firstAddress(" 198.51.100.4 ")).isEqualTo("198.51.100.4");
    }

    @Test
    void theHeaderListIsReadFromOneCommaSeparatedSetting() {
        assertThat(ClientIpHeaders.parse("CF-Connecting-IP, X-Forwarded-For"))
                .containsExactly("CF-Connecting-IP", "X-Forwarded-For");
        assertThat(ClientIpHeaders.parse("")).isEmpty();
        assertThat(ClientIpHeaders.parse(" , bad header!, X-Real-IP")).containsExactly("X-Real-IP");
        assertThat(ClientIpHeaders.DEFAULT).containsExactly("X-Real-IP");
    }

    @Test
    void passwordNeverStored() throws Exception {
        login("alice", "Sup3rSecret!").andExpect(status().isUnauthorized());
        login("ghost", "Sup3rSecret!").andExpect(status().isUnauthorized());

        // Every column of every stored row, read straight from the table so a new column is covered too.
        List<java.util.Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM user_access_log");
        assertThat(rows).hasSize(2);
        rows.forEach(row -> row.values().forEach(value ->
                assertThat(String.valueOf(value)).doesNotContain("Sup3rSecret!")));
    }

    @Test
    void aVeryLongTypedUsernameIsStoredShortened() throws Exception {
        login("x".repeat(2000), "nope").andExpect(status().isUnauthorized());

        assertThat(logs.findAll()).singleElement().satisfies(row ->
                assertThat(row.getUsername()).isEqualTo("x...x"));
    }

    @Test
    void listFiltersByUserEventAndDate() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row(UserAccessLog.Event.SIGN_IN, "alice", now.minusDays(10)));
        logs.save(row(UserAccessLog.Event.SIGN_IN_FAILED, "alice", now.minusDays(2)));
        logs.save(row(UserAccessLog.Event.SIGN_IN, "Bob", now.minusDays(2)));
        logs.save(row(UserAccessLog.Event.SIGN_OUT, "alice", now));

        mockMvc.perform(get(LOGS).header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4))
                .andExpect(jsonPath("$.data[0].event").value("SIGN_OUT"))
                .andExpect(jsonPath("$.data[3].username").value("alice"));

        mockMvc.perform(get(LOGS).param("username", "ALI").header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.length()").value(3));
        mockMvc.perform(get(LOGS).param("event", "SIGN_IN").header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(get(LOGS).param("from", now.minusDays(3).toLocalDate().toString())
                        .param("to", now.minusDays(2).toLocalDate().toString())
                        .header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.length()").value(2));
        mockMvc.perform(get(LOGS).param("username", "alice").param("event", "SIGN_IN_FAILED")
                        .param("from", now.minusDays(3).toLocalDate().toString())
                        .header("Authorization", "Bearer " + readerToken))
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    void aMalformedDateIsRejectedRatherThanIgnored() throws Exception {
        // Ignored, a typo would quietly widen the window to the whole log.
        for (String path : List.of(LOGS, LOGS + "/export")) {
            for (String param : List.of("from", "to")) {
                mockMvc.perform(get(path).param(param, "31/12/2026").header("Authorization", "Bearer " + readerToken))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.message").value("'" + param + "' must be a date written yyyy-mm-dd"));
            }
            // Present but empty is the same as absent.
            mockMvc.perform(get(path).param("from", "").param("to", " ").header("Authorization", "Bearer " + readerToken))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void listNeedsAuditPermission() throws Exception {
        String token = tokenFor(user("nobody", null, null));
        mockMvc.perform(get(LOGS).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mockMvc.perform(get(LOGS + "/export").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void exportHonoursFiltersAndEscapes() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row(UserAccessLog.Event.SIGN_IN_FAILED, "=cmd,\"x\"", now));
        logs.save(row(UserAccessLog.Event.SIGN_IN, "alice", now));

        MvcResult result = mockMvc.perform(get(LOGS + "/export").param("event", "SIGN_IN_FAILED")
                        .header("Authorization", "Bearer " + readerToken))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getContentType()).startsWith("text/csv");
        assertThat(result.getResponse().getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"user-access-log.csv\"");
        String csv = result.getResponse().getContentAsString();
        String[] lines = csv.split("\r?\n");
        assertThat(lines).hasSize(2);
        assertThat(lines[0]).isEqualTo("When,User,Event,Method,Failure reason,IP address,User agent");
        assertThat(lines[1]).contains("\"'=cmd,\"\"x\"\"\"").contains("SIGN_IN_FAILED");
    }

    @Test
    void csvWriterDefusesALeadingTabOrLineBreak() {
        // OWASP's list: a spreadsheet may skip leading whitespace and still run what follows as a formula.
        assertThat(CsvWriter.row("\t=1", "\r=1", "\n=1", "a\tb"))
                .isEqualTo("'\t=1,\"'\r=1\",\"'\n=1\",a\tb");
    }

    @Test
    void csvWriterEscapes() {
        assertThat(CsvWriter.row("a", "b,c", "d\"e", "f\ng", "=1", "+1", "-1", "@x", null))
                .isEqualTo("a,\"b,c\",\"d\"\"e\",\"f\ng\",'=1,'+1,'-1,'@x,");
    }

    @Test
    void signInStillWorksWhenLoggingFails() throws Exception {
        // A real failure of the log's own insert. A mock would give this class its own Spring
        // context, and the suite already runs at the edge of the database's connection limit.
        jdbc.execute("ALTER TABLE user_access_log ADD CONSTRAINT reject_every_row CHECK (false) NOT VALID");
        try {
            login("alice", PASSWORD)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.token").isNotEmpty());
            login("alice", "nope").andExpect(status().isUnauthorized());
        } finally {
            jdbc.execute("ALTER TABLE user_access_log DROP CONSTRAINT reject_every_row");
        }
        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void purgeRemovesRowsPastRetention() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        logs.save(row(UserAccessLog.Event.SIGN_IN, "old", now.minusDays(40)));
        logs.save(row(UserAccessLog.Event.SIGN_IN, "recent", now.minusDays(10)));
        retention.setDays(30);

        assertThat(purgeJob.purge()).isEqualTo(1);
        assertThat(logs.findAll()).extracting(UserAccessLog::getUsername).containsExactly("recent");

        retention.setDays(5);
        assertThat(purgeJob.purge()).isEqualTo(1);
        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void scheduledPurgeRemovesRows() {
        logs.save(row(UserAccessLog.Event.SIGN_IN, "old", LocalDateTime.now(ZoneOffset.UTC).minusDays(40)));

        purgeJob.scheduledPurge();

        assertThat(logs.findAll()).isEmpty();
    }

    @Test
    void signOutStillWorksWhenUserLookupFails() throws Exception {
        String token = tokenFor(alice);
        // A real failure of the account lookup: the users table is briefly not there. Nothing else
        // on the logout path reads it, so only the logging path's lookup fails.
        jdbc.execute("ALTER TABLE users RENAME TO users_unavailable");
        try {
            mockMvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        } finally {
            jdbc.execute("ALTER TABLE users_unavailable RENAME TO users");
        }
        assertThat(logs.findAll()).isEmpty();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private org.springframework.test.web.servlet.ResultActions login(String username, String password)
            throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("User-Agent", "JUnit-Agent/1.0")
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private static String body(MvcResult result) throws Exception {
        // The timestamp differs between any two responses; everything else must be identical.
        return result.getResponse().getContentAsString().replaceAll("\"timestamp\":\"[^\"]*\",?", "");
    }

    private UserAccessLog row(UserAccessLog.Event event, String username, LocalDateTime at) {
        return UserAccessLog.builder().event(event).username(username).createdAt(at)
                .method(UserAccessLog.Method.PASSWORD).ipAddress("10.0.0.1").userAgent("ua").build();
    }

    private User user(String username, LocalDateTime disabledAt, LocalDateTime lockedUntil) {
        return userRepository.save(User.builder()
                .username(username).firstName("T").lastName("U").email(username + "@test.com")
                .password(passwordEncoder.encode(PASSWORD)).loginOption(LoginOption.NATIVE)
                .roleIds(List.of()).isInternal(true).createdAt(LocalDateTime.now())
                .failedLoginAttempts(0).disabledAt(disabledAt).lockedUntil(lockedUntil).build());
    }

    private String tokenFor(User user, String... authorities) {
        return jwtService.generateToken(user.getUsername(),
                java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
    }
}
