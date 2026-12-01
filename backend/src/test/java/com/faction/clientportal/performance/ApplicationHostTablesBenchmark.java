package com.faction.clientportal.performance;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.ManagerDashboardFilters;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.Team;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.TeamRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.scheduled.VulnerabilityPastDueJob;
import com.faction.clientportal.security.RequiresPermissionAuthorizationManager;
import com.faction.clientportal.service.ApplicationService;
import com.faction.clientportal.service.AssessmentService;
import com.faction.clientportal.service.GlobalVulnerabilityService;
import com.faction.clientportal.service.ManagerDashboardService;
import com.faction.clientportal.service.RemediationQueueService;
import com.faction.clientportal.service.RetestActivityLogService;
import com.faction.clientportal.service.WorkflowCatalogService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Timings and statement counts of the reads behind the tables that name an application, on a
 * large data set: 5,000 applications with 30 address entries each, 20,000 assessments, 50,000
 * vulnerabilities and enough retests to fill every retest table.
 *
 * <p>Never part of the normal suite. It is tagged {@code performance}, which the surefire
 * configuration excludes by default, and it also requires the {@code groups} system property to
 * name that tag, so a build that reuses this test class with its own tag settings skips it too.
 * Run it with:
 *
 * <pre>mvn test -Dgroups=performance -Dtest=ApplicationHostTablesBenchmark</pre>
 *
 * <p>Each read is the public service method the page's controller endpoint calls, with the page
 * size, sort and default filters the page requests. After three warm-up calls, twenty calls are
 * timed, and one line per read is printed: {@code PERF <name> median=<ms> p95=<ms> statements=<n>},
 * where statements is the median number of statements Hibernate prepared per call. It asserts
 * nothing about time: it exists to compare two builds on the same machine.
 *
 * <p>The seed is deterministic (no randomness), so two runs see exactly the same rows. The class
 * only uses methods and constructors that predate application host names, so the same file
 * measures a baseline build as well.
 */
@Tag("performance")
@EnabledIfSystemProperty(named = "groups", matches = "(.*,)?\\s*performance\\s*(,.*)?")
@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        // generate_statistics also logs a summary per session; keep the output to the PERF lines.
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF",
        "logging.level.org.hibernate.stat=OFF"
})
@ActiveProfiles("test")
class ApplicationHostTablesBenchmark extends TestContainersConfig {

    private static final int ORGANIZATIONS = 5;
    private static final int APPLICATIONS = 5_000;
    private static final int ENTRIES_PER_APPLICATION = 30;
    private static final int ASSESSMENTS = 20_000;
    private static final int VULNERABILITIES = 50_000;
    private static final int RETESTS = 3_000;
    private static final int ASSESSORS = 20;
    private static final int TYPES_AND_TEAMS = 5;
    private static final int SAVE_CHUNK = 500;

    private static final int WARM_UP_CALLS = 3;
    private static final int TIMED_CALLS = 20;

    /** The scoped user's organization: one in five applications. */
    private static final int SCOPED_ORGANIZATION = 1;
    /** Holds the only address containing {@link #HOST_ONLY_TERM}, as a non-primary entry. */
    private static final int HOST_SEARCH_APPLICATION = 4_241;
    private static final int HOST_SEARCH_ENTRY = 17;
    private static final String HOST_ONLY_TERM = "legacy-mainframe";

    /** Runs every minute and would rewrite the seeded findings while they are measured. */
    @MockitoBean private VulnerabilityPastDueJob pastDueJob;

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private WorkflowCatalogService workflowCatalogService;
    @Autowired private OrganizationRepository organizationRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AssessmentTypeRepository assessmentTypeRepository;
    @Autowired private TeamRepository teamRepository;

    @Autowired private ApplicationService applicationService;
    @Autowired private AssessmentService assessmentService;
    @Autowired private ManagerDashboardService managerDashboardService;
    @Autowired private GlobalVulnerabilityService globalVulnerabilityService;
    @Autowired private RemediationQueueService remediationQueueService;
    @Autowired private RetestActivityLogService retestActivityLogService;

    private final List<String> organizationIds = new ArrayList<>();
    private final List<String> applicationIds = new ArrayList<>();

    @Test
    void measure() {
        long seedStart = System.nanoTime();
        seed();
        jdbcTemplate.execute("VACUUM ANALYZE");
        System.out.printf(Locale.ROOT,
                "SEED organizations=%d applications=%d entries=%d assessments=%d vulnerabilities=%d retests=%d seconds=%.1f%n",
                count("organizations"), count("applications"),
                jdbcTemplate.queryForObject("SELECT sum(jsonb_array_length(urls)) FROM applications", Long.class),
                count("assessments"), count("vulnerabilities"), count("retests"),
                (System.nanoTime() - seedStart) / 1e9);

        Authentication admin = auth("perf-admin", RequiresPermissionAuthorizationManager.SUPER_ADMIN);
        Authentication scoped = auth("perf-scoped",
                Permission.APPLICATIONS_READ_ORG.getPermission(),
                Permission.ASSESSMENTS_READ_ORG.getPermission(),
                Permission.VULNERABILITIES_READ_ORG.getPermission());
        Authentication owner = auth("perf-owner",
                Permission.APPLICATIONS_READ_OWNED.getPermission(),
                Permission.ASSESSMENTS_READ_OWNED.getPermission(),
                Permission.VULNERABILITIES_READ_OWNED.getPermission());
        Authentication manager = auth("perf-admin", Permission.MANAGER_DASHBOARD_READ_ALL.getPermission());

        LocalDate today = LocalDate.now();
        // Engagements calendar: from the first day of last month to the last day of next month.
        LocalDateTime calendarStart = today.withDayOfMonth(1).minusMonths(1).atStartOfDay();
        LocalDateTime calendarEnd = today.withDayOfMonth(1).plusMonths(2).minusDays(1).atTime(23, 59, 59);
        // An application in the scoped user's organization, so both callers can open its tab.
        String tabApplication = applicationIds.get(SCOPED_ORGANIZATION);

        // Applications list: 10 per page, sorted by name.
        Pageable applicationsPage = PageRequest.of(0, 10, Sort.by("name"));
        measure("applications.admin", () -> applicationService.searchApplications(
                null, null, null, null, applicationsPage, admin));
        measure("applications.scoped", () -> applicationService.searchApplications(
                null, null, null, null, applicationsPage, scoped));
        measure("applications.hostSearch.admin", () -> applicationService.searchApplications(
                HOST_ONLY_TERM, null, null, null, applicationsPage, admin));
        measure("applications.hostSearch.scoped", () -> applicationService.searchApplications(
                HOST_ONLY_TERM, null, null, null, applicationsPage, scoped));

        // Assessments: 10 per page, newest first, completed hidden.
        Pageable newestTen = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt"));
        measure("assessments.admin", () -> assessments(Boolean.FALSE, newestTen, admin));
        measure("assessments.scoped", () -> assessments(Boolean.FALSE, newestTen, scoped));
        // Engagements list: the same endpoint without the completed filter.
        measure("engagements.admin", () -> assessments(null, newestTen, admin));
        measure("engagements.scoped", () -> assessments(null, newestTen, scoped));
        // Engagements calendar: up to 1,000 by start date.
        Pageable calendarPage = PageRequest.of(0, 1000, Sort.by(Sort.Direction.ASC, "startDate"));
        measure("engagements.calendar.admin", () -> assessmentService.getAssessmentsByDateRange(
                calendarStart, calendarEnd, calendarPage, admin));
        measure("engagements.calendar.scoped", () -> assessmentService.getAssessmentsByDateRange(
                calendarStart, calendarEnd, calendarPage, scoped));
        // The application's assessments tab: up to 1,000, newest first.
        Pageable tabPage = PageRequest.of(0, 1000, Sort.by(Sort.Direction.DESC, "createdAt"));
        measure("applicationAssessments.admin", () -> assessmentService.getAssessmentsByApplication(
                tabApplication, tabPage, admin));
        measure("applicationAssessments.scoped", () -> assessmentService.getAssessmentsByApplication(
                tabApplication, tabPage, scoped));

        // Manager dashboard: 25 per page, the endpoint's own order, the last 30 days.
        ManagerDashboardFilters lastThirtyDays = ManagerDashboardFilters.builder()
                .startDateFrom(today.minusDays(30).atStartOfDay())
                .startDateTo(today.atTime(23, 59, 59))
                .build();
        measure("managerDashboard.assessments", () -> managerDashboardService.searchAssessments(
                lastThirtyDays, PageRequest.of(0, 25), manager));

        // Vulnerabilities: 10 per page, open only, the repository's default order.
        Pageable firstTen = PageRequest.of(0, 10);
        measure("vulnerabilities.admin", () -> globalVulnerabilityService.searchVulnerabilities(
                null, null, null, null, null, null, false, null, null, firstTen, admin));
        measure("vulnerabilities.scoped", () -> globalVulnerabilityService.searchVulnerabilities(
                null, null, null, null, null, null, false, null, null, firstTen, scoped));

        // Remediation: both tabs, 10 per page, the queue's own order; and the app owner dashboard.
        measure("remediation.vulnerabilities.admin", () -> remediation("VULNERABILITY", firstTen, admin));
        measure("remediation.vulnerabilities.scoped", () -> remediation("VULNERABILITY", firstTen, scoped));
        measure("remediation.retests.admin", () -> remediation("RETEST", firstTen, admin));
        measure("remediation.retests.scoped", () -> remediation("RETEST", firstTen, scoped));
        measure("appOwnerDashboard.remediation", () -> remediation("VULNERABILITY", firstTen, owner));

        // Retest log: 25 per page, newest verdict first, the last 7 days.
        measure("retestLog", () -> retestActivityLogService.list(
                today.minusDays(6).atStartOfDay(), today.atTime(LocalTime.MAX), null,
                PageRequest.of(0, 25, Sort.by(Sort.Direction.DESC, "closedDate"))));
    }

    private Page<?> assessments(Boolean showCompleted, Pageable pageable, Authentication authentication) {
        // The overload AssessmentController#searchAssessments calls, with the page's defaults.
        return assessmentService.searchAssessmentsAdvanced(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, showCompleted, null, null, null,
                null, null, null, pageable, authentication);
    }

    private Page<?> remediation(String type, Pageable pageable, Authentication authentication) {
        return remediationQueueService.list(null, null, null, null, null, null, type, null, false,
                pageable, authentication);
    }

    // ── Measuring ──────────────────────────────────────────────────────────────

    private void measure(String name, Supplier<Page<?>> read) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        Page<?> first = null;
        for (int i = 0; i < WARM_UP_CALLS; i++) {
            first = read.get();
        }
        System.out.printf(Locale.ROOT, "ROWS %s rows=%d total=%d%n",
                name, first.getNumberOfElements(), first.getTotalElements());

        double[] millis = new double[TIMED_CALLS];
        long[] statements = new long[TIMED_CALLS];
        for (int i = 0; i < TIMED_CALLS; i++) {
            long before = statistics.getPrepareStatementCount();
            long start = System.nanoTime();
            read.get();
            millis[i] = (System.nanoTime() - start) / 1e6;
            statements[i] = statistics.getPrepareStatementCount() - before;
        }
        Arrays.sort(millis);
        Arrays.sort(statements);
        // Median of an even count: the mean of the middle two. p95: nearest rank.
        double median = (millis[TIMED_CALLS / 2 - 1] + millis[TIMED_CALLS / 2]) / 2;
        double p95 = millis[(int) Math.ceil(0.95 * TIMED_CALLS) - 1];
        // Statistics are global; the median ignores a statement a background job sends meanwhile.
        long statementMedian = statements[TIMED_CALLS / 2];
        System.out.printf(Locale.ROOT, "PERF %s median=%.1f p95=%.1f statements=%d%n",
                name, median, p95, statementMedian);
    }

    // ── Seeding ────────────────────────────────────────────────────────────────

    private void seed() {
        workflowCatalogService.load(); // creates the default workflow if bootstrap has not

        for (int o = 0; o < ORGANIZATIONS; o++) {
            organizationIds.add(organizationRepository.save(Organization.builder()
                    .name(String.format(Locale.ROOT, "Perf Org %d", o)).description("Perf").build()).getId());
        }
        user("perf-admin", organizationIds.get(0), true);
        user("perf-scoped", organizationIds.get(SCOPED_ORGANIZATION), false);
        String ownerId = user("perf-owner", organizationIds.get(SCOPED_ORGANIZATION), false).getId();
        List<String> assessorIds = new ArrayList<>();
        List<String> assessorNames = new ArrayList<>();
        for (int u = 0; u < ASSESSORS; u++) {
            User assessor = user(String.format(Locale.ROOT, "perf-assessor-%02d", u), organizationIds.get(0), true);
            assessorIds.add(assessor.getId());
            assessorNames.add(assessor.getUsername());
        }
        List<String> typeIds = new ArrayList<>();
        List<String> teamIds = new ArrayList<>();
        for (int t = 0; t < TYPES_AND_TEAMS; t++) {
            typeIds.add(assessmentTypeRepository.save(AssessmentType.builder()
                    .name("Perf Type " + t).build()).getId());
            teamIds.add(teamRepository.save(Team.builder().name("Perf Team " + t).build()).getId());
        }

        seedApplications(ownerId);

        execute("""
                INSERT INTO assessments (id, name, application_id, organization_id, assessment_type_id, team_id,
                    workflow_id, status, assessor_id, assessor_ids, start_date, planned_end_date, completed_date,
                    peer_review_status, created_at, updated_at)
                SELECT md5('perf-a' || g)::uuid::text, 'Perf Assessment ' || g, app.id, app.organization_id,
                       ({types})[g % {typeCount} + 1], ({teams})[g % {typeCount} + 1], 'default',
                       CASE WHEN d.start_date + interval '14 days' < now() AND (g / 7) % 10 < 6 THEN 'Completed'
                            WHEN (g / 7) % 10 < 8 THEN 'Testing' ELSE 'New' END,
                       u.id, jsonb_build_array(u.id),
                       d.start_date, d.start_date + interval '14 days',
                       CASE WHEN d.start_date + interval '14 days' < now() AND (g / 7) % 10 < 6
                            THEN d.start_date + interval '14 days' END,
                       0, d.start_date - interval '7 days', now()
                FROM generate_series(1, {assessments}) g
                JOIN (SELECT id, organization_id, row_number() OVER (ORDER BY app_id) - 1 AS n
                      FROM applications) app ON app.n = g % {applications}
                CROSS JOIN LATERAL (SELECT ({assessors})[g % {assessorCount} + 1] AS id) u
                CROSS JOIN LATERAL (
                    SELECT date_trunc('day', now()) - make_interval(days => (g * 7) % 1155 - 60) AS start_date) d
                """, typeIds, teamIds, assessorIds);

        // Opened over three years: older than 120 days 90% closed, newer all open. Severity 4
        // (informational) has no due date. Six in seven overdue open findings are Past Due.
        execute("""
                INSERT INTO vulnerabilities (id, assessment_id, name, severity, status, opened_at, closed_at,
                    due_at, warning_at, deleted_at, exception_expiry_date, display_order, comments, subscribers,
                    field_definitions, field_values, exception_files, past_due_reminder_count, created_at, updated_at)
                SELECT md5('perf-v' || g)::uuid::text, md5('perf-a' || (g % {assessments} + 1))::uuid::text,
                       'Perf Finding ' || g, (g / 3) % 5, s.status, b.opened_at,
                       CASE WHEN b.closed THEN b.opened_at + interval '30 days' END,
                       d.due_at, d.due_at - interval '20 days', NULL, NULL,
                       g % 40, '[]'::jsonb, '[]'::jsonb, '[]'::jsonb, '{}'::jsonb, '[]'::jsonb, 0, b.opened_at, now()
                FROM generate_series(1, {vulnerabilities}) g
                CROSS JOIN LATERAL (
                    SELECT now() - make_interval(days => g % 1095) AS opened_at,
                           (g % 1095) > 120 AND (g / 7) % 10 <> 0 AS closed) b
                CROSS JOIN LATERAL (
                    SELECT CASE WHEN (g / 3) % 5 = 4 OR b.closed THEN NULL
                                ELSE b.opened_at + make_interval(days => (ARRAY[30, 60, 90, 180])[(g / 3) % 5 + 1])
                           END AS due_at) d
                CROSS JOIN LATERAL (
                    SELECT CASE WHEN b.closed THEN 'Closed'
                                WHEN d.due_at < now() AND (g / 19) % 7 <> 0 THEN 'Past Due'
                                ELSE 'Open' END AS status) s
                """, typeIds, teamIds, assessorIds);

        // Open retests for the remediation tab, and verdicts spread over the last 12 days for the log.
        execute("""
                INSERT INTO retests (id, vulnerability_id, assessment_id, application_id, status, result,
                    scheduled_start_date, scheduled_end_date, closed_date, completed_by, assigned_assessor_ids,
                    created_by, last_updated_by, created_at, updated_at)
                SELECT md5('perf-r' || g)::uuid::text, v.id, v.assessment_id, a.application_id, s.status,
                       CASE s.status WHEN 'PASSED' THEN 'PASS' WHEN 'FAILED' THEN 'FAIL' END,
                       now() - make_interval(days => g % 30), now() - make_interval(days => g % 30) + interval '5 days',
                       CASE WHEN s.status IN ('PASSED', 'FAILED') THEN now() - make_interval(hours => g % 300) END,
                       CASE WHEN s.status IN ('PASSED', 'FAILED') THEN ({assessorNames})[g % {assessorCount} + 1] END,
                       jsonb_build_array(({assessors})[g % {assessorCount} + 1]),
                       'perf', 'perf', now(), now()
                FROM generate_series(1, {retests}) g
                JOIN vulnerabilities v ON v.id = md5('perf-v' || ((g * 13) % {vulnerabilities} + 1))::uuid::text
                JOIN assessments a ON a.id = v.assessment_id
                CROSS JOIN LATERAL (
                    -- g / 7, not g: the organization already follows g % 5, and pairing the two
                    -- would leave some organizations with no open retest at all.
                    SELECT (ARRAY['REQUESTED', 'SCHEDULED', 'IN_PROGRESS', 'PASSED', 'FAILED'])[(g / 7) % 5 + 1] AS status) s
                """.replace("{assessorNames}", sqlArray(assessorNames)), typeIds, teamIds, assessorIds);
    }

    /**
     * Saved through the repository in chunks, so the address lists are stored exactly as the
     * application stores them. Entry 0 is the application's URL; the rest alternate between more
     * URLs and server names.
     */
    private void seedApplications(String ownerId) {
        LocalDateTime created = LocalDateTime.of(2024, 1, 1, 0, 0);
        List<Application> chunk = new ArrayList<>();
        for (int i = 0; i < APPLICATIONS; i++) {
            List<ApplicationUrl> entries = new ArrayList<>();
            entries.add(new ApplicationUrl(String.format(Locale.ROOT, "https://app%05d.example.com", i), "Production"));
            for (int e = 1; e < ENTRIES_PER_APPLICATION; e++) {
                if (i == HOST_SEARCH_APPLICATION && e == HOST_SEARCH_ENTRY) {
                    entries.add(new ApplicationUrl(HOST_ONLY_TERM + "-07.corp.internal", null));
                } else if (e % 2 == 1) {
                    entries.add(new ApplicationUrl(String.format(Locale.ROOT, "app%05d-node%02d.internal", i, e), null));
                } else {
                    entries.add(new ApplicationUrl(
                            String.format(Locale.ROOT, "https://app%05d.example.com/svc%02d", i, e),
                            String.format(Locale.ROOT, "Service %02d", e)));
                }
            }
            List<AssignedUser> assigned = new ArrayList<>();
            if (i % 1000 == SCOPED_ORGANIZATION) {
                // The app owner holds five applications.
                assigned.add(AssignedUser.builder().userId(ownerId).accessLevel("WRITE").build());
            }
            chunk.add(Application.builder()
                    .appId(String.format(Locale.ROOT, "PA-%05d", i))
                    .name(String.format(Locale.ROOT, "Perf App %05d", i))
                    .description("Seeded for the table benchmark")
                    .organizationId(organizationIds.get(i % ORGANIZATIONS))
                    .status(ApplicationStatus.PRODUCTION)
                    .ownerName(String.format(Locale.ROOT, "Owner %02d", i % 50))
                    .ownerEmail(String.format(Locale.ROOT, "owner%02d@example.com", i % 50))
                    .technologies(new ArrayList<>(List.of("Java", "PostgreSQL")))
                    .urls(entries)
                    .assignedUsers(assigned)
                    .createdAt(created.plusMinutes(i))
                    .build());
            if (chunk.size() == SAVE_CHUNK) {
                saveChunk(chunk);
            }
        }
        saveChunk(chunk);
    }

    private void saveChunk(List<Application> chunk) {
        if (chunk.isEmpty()) {
            return;
        }
        List<Application> saved = transactionTemplate.execute(status -> applicationRepository.saveAll(chunk));
        saved.forEach(a -> applicationIds.add(a.getId()));
        chunk.clear();
    }

    private User user(String username, String organizationId, boolean internal) {
        return userRepository.save(User.builder()
                .username(username).firstName("Perf").lastName(username).email(username + "@example.com")
                .password("x").loginOption(LoginOption.NATIVE).organizationId(organizationId)
                .isInternal(internal).failedLoginAttempts(0).createdAt(LocalDateTime.now()).build());
    }

    private void execute(String template, List<String> typeIds, List<String> teamIds, List<String> assessorIds) {
        jdbcTemplate.execute(template
                .replace("{types}", sqlArray(typeIds))
                .replace("{teams}", sqlArray(teamIds))
                .replace("{assessors}", sqlArray(assessorIds))
                .replace("{typeCount}", String.valueOf(TYPES_AND_TEAMS))
                .replace("{assessorCount}", String.valueOf(ASSESSORS))
                .replace("{applications}", String.valueOf(APPLICATIONS))
                .replace("{assessments}", String.valueOf(ASSESSMENTS))
                .replace("{vulnerabilities}", String.valueOf(VULNERABILITIES))
                .replace("{retests}", String.valueOf(RETESTS)));
    }

    /** A text array literal; the values are generated ids and names, never user input. */
    private static String sqlArray(List<String> values) {
        return values.stream().map(v -> "'" + v.replace("'", "''") + "'")
                .collect(Collectors.joining(", ", "ARRAY[", "]::text[]"));
    }

    private long count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private static Authentication auth(String username, String... authorities) {
        List<GrantedAuthority> granted = Arrays.stream(authorities)
                .map(a -> (GrantedAuthority) new SimpleGrantedAuthority(a)).toList();
        return new UsernamePasswordAuthenticationToken(username, null, granted);
    }
}
