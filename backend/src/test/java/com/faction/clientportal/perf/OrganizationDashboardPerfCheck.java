package com.faction.clientportal.perf;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.VulnerabilitySla;
import com.faction.clientportal.repository.AssessmentWorkflowRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.repository.VulnerabilitySearchCriteria;
import com.faction.clientportal.repository.VulnerabilityTracking;
import com.faction.clientportal.service.WorkflowCatalogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Times the organizational dashboard's aggregate and the tracked vulnerability list (page + count)
 * on about 50,000 opened findings over 200 assessments and 3 workflows. Gated like
 * {@link AssessmentWorkflowsPerfCheck}: runs only with {@code -Dperf.check=true}.
 *
 * <p>Each statement is timed warm (median of several runs through the repository, as the app sends
 * it) and its plan is captured with {@code auto_explain} ({@code ANALYZE, BUFFERS}) inside the
 * measuring transaction, read back from the database container's log. No new Spring context: this
 * is a plain {@code @SpringBootTest} on the shared test configuration. Its rows carry an
 * {@code odperf-} prefix and are removed afterwards.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "perf.check", matches = "true")
class OrganizationDashboardPerfCheck extends TestContainersConfig {

    private static final int ASSESSMENTS = 200;
    private static final int FINDINGS = 55_000; // ~50,000 opened after 1 in 11 is left unopened
    private static final int RUNS = 7;

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private AssessmentWorkflowRepository workflowRepository;
    @Autowired private WorkflowCatalogService workflowCatalogService;

    @Test
    void measure() throws Exception {
        try {
            seed();
            jdbcTemplate.execute("VACUUM ANALYZE");
            System.out.println(jdbcTemplate.queryForObject("SELECT format('Seeded: %s opened findings, %s assessments',"
                    + " (SELECT count(*) FROM vulnerabilities WHERE id LIKE 'odperf-%' AND opened_at IS NOT NULL),"
                    + " (SELECT count(*) FROM assessments WHERE id LIKE 'odperf-%'))", String.class));

            VulnerabilitySearchCriteria all = VulnerabilitySearchCriteria.builder().includeClosed(true).build();
            measure("Dashboard aggregate (dashboardCounts, unfiltered)",
                    () -> vulnerabilityRepository.dashboardCounts(all));
            measure("List tracked=true includeClosed=true, page 0 size 10 (+ count)",
                    () -> vulnerabilityRepository.searchVulnerabilities(
                            all.toBuilder().tracked(true).build(), PageRequest.of(0, 10)));
            measure("List tracked=true slaState=OUTSIDE, page 0 size 10 (+ count)",
                    () -> vulnerabilityRepository.searchVulnerabilities(
                            all.toBuilder().tracked(true).slaState(VulnerabilityTracking.SlaState.OUTSIDE).build(),
                            PageRequest.of(0, 10)));
            measure("List tracked=true exceptionState=EXPIRING, page 0 size 10 (+ count)",
                    () -> vulnerabilityRepository.searchVulnerabilities(
                            all.toBuilder().tracked(true)
                                    .exceptionState(VulnerabilityTracking.ExceptionState.EXPIRING).build(),
                            PageRequest.of(0, 10)));
        } finally {
            jdbcTemplate.update("DELETE FROM vulnerabilities WHERE id LIKE 'odperf-%'");
            jdbcTemplate.update("DELETE FROM assessments WHERE id LIKE 'odperf-%'");
            jdbcTemplate.update("DELETE FROM applications WHERE id LIKE 'odperf-%'");
            jdbcTemplate.update("DELETE FROM organizations WHERE id LIKE 'odperf-%'");
            jdbcTemplate.update("DELETE FROM assessment_workflows WHERE id LIKE 'odperf-%'");
        }
    }

    private void measure(String name, Supplier<Object> call) throws Exception {
        // Warm up, then time RUNS calls, each in its own transaction as a request would be.
        transactionTemplate.execute(status -> call.get());
        List<Double> ms = new ArrayList<>();
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            transactionTemplate.execute(status -> call.get());
            ms.add((System.nanoTime() - start) / 1e6);
        }
        ms.sort(Double::compare);

        // One more run with auto_explain on for this transaction only.
        String marker = "odperf-plan-" + System.nanoTime();
        int logStart = postgres().getLogs().length();
        transactionTemplate.execute(status -> {
            jdbcTemplate.execute("LOAD 'auto_explain'");
            jdbcTemplate.execute("SET LOCAL auto_explain.log_min_duration = 0");
            jdbcTemplate.execute("SET LOCAL auto_explain.log_analyze = on");
            jdbcTemplate.execute("SET LOCAL auto_explain.log_buffers = on");
            jdbcTemplate.execute("SET LOCAL auto_explain.log_timing = on");
            jdbcTemplate.queryForObject("SELECT '" + marker + "'", String.class);
            return call.get();
        });
        Thread.sleep(500); // let the container's log catch up
        String log = postgres().getLogs().substring(logStart);

        System.out.println("\n=== " + name);
        System.out.println(String.format(Locale.ROOT, "wall ms (repository call, warm, %d runs): min %.1f, median %.1f, max %.1f",
                RUNS, ms.getFirst(), ms.get(ms.size() / 2), ms.getLast()));
        System.out.println(log);
    }

    private void seed() {
        workflowCatalogService.load(); // Default Workflow
        workflowRepository.save(workflow("odperf-wf-1", List.of(
                new VulnerabilitySla("CRITICAL", 14, 7), new VulnerabilitySla("HIGH", 30, 10),
                new VulnerabilitySla("MEDIUM", 90, 30), new VulnerabilitySla("LOW", 180, 30))));
        workflowRepository.save(workflow("odperf-wf-2", List.of(new VulnerabilitySla("HIGH", 60, 30))));
        workflowRepository.save(workflow("odperf-wf-3", List.of(
                new VulnerabilitySla("CRITICAL", 7, 3), new VulnerabilitySla(" high ", 30, 10),
                new VulnerabilitySla("MEDIUM", 120, 45))));

        jdbcTemplate.execute("""
                INSERT INTO organizations (id, name, remediation_owner_ids)
                SELECT 'odperf-org-' || g, 'OD Perf Org ' || g, '[]'::jsonb FROM generate_series(1, 20) g""");
        jdbcTemplate.execute("""
                INSERT INTO applications (id, name, organization_id, created_at)
                SELECT 'odperf-app-' || g, 'OD Perf App ' || g, 'odperf-org-' || (g % 20 + 1), now()
                FROM generate_series(1, 100) g""");
        jdbcTemplate.execute("""
                INSERT INTO assessments (id, name, application_id, organization_id, assessment_type_id, team_id,
                    workflow_id, status, assessor_id, assessor_ids, peer_review_status, created_at, updated_at)
                SELECT 'odperf-a-' || g, 'OD Perf Assessment ' || g,
                       'odperf-app-' || (g %% 100 + 1), 'odperf-org-' || ((g %% 100 + 1) %% 20 + 1),
                       'odperf-type', 'odperf-team', 'odperf-wf-' || (g %% 3 + 1), 'Testing',
                       'odperf-user', jsonb_build_array('odperf-user'), 0, now(), now()
                FROM generate_series(1, %d) g""".formatted(ASSESSMENTS));
        // Severity spread over all five; 1 in 11 never opened; ~45% closed; ~4% Exception with an
        // expiry from 30 days ago to 300 days ahead; open findings due between 60 days ago and 120 ahead.
        jdbcTemplate.execute("""
                INSERT INTO vulnerabilities (id, assessment_id, name, severity, status, opened_at, closed_at,
                    due_at, warning_at, exception_expiry_date, display_order, comments, subscribers,
                    field_definitions, field_values, exception_files, past_due_reminder_count, created_at, updated_at)
                SELECT 'odperf-v-' || g, 'odperf-a-' || (g %% %d + 1), 'OD Perf Finding ' || g, (g / 7) %% 5,
                       s.status,
                       CASE WHEN g %% 11 = 0 THEN NULL ELSE now() - make_interval(days => g %% 400) END,
                       CASE WHEN s.status = 'Closed' THEN now() - make_interval(days => g %% 30) END,
                       now() + make_interval(days => (g %% 180) - 60),
                       now() + make_interval(days => (g %% 180) - 80),
                       CASE WHEN s.status = 'Exception' THEN now() + make_interval(days => (g %% 330) - 30) END,
                       0, '[]'::jsonb, '[]'::jsonb, '[]'::jsonb, '{}'::jsonb, '[]'::jsonb, 0, now(), now()
                FROM generate_series(1, %d) g
                CROSS JOIN LATERAL (
                    SELECT CASE WHEN (g / 13) %% 100 < 45 THEN 'Closed'
                                WHEN (g / 17) %% 25 = 3 THEN 'Exception'
                                ELSE 'Open' END AS status) s""".formatted(ASSESSMENTS, FINDINGS));
    }

    private static AssessmentWorkflow workflow(String id, List<VulnerabilitySla> slas) {
        return AssessmentWorkflow.builder().id(id).name("OD Perf " + id)
                .vulnerabilitySlas(new ArrayList<>(slas))
                .build();
    }

    private static PostgreSQLContainer<?> postgres() throws ReflectiveOperationException {
        Field field = TestContainersConfig.class.getDeclaredField("postgresqlContainer");
        field.setAccessible(true);
        return (PostgreSQLContainer<?>) field.get(null);
    }
}
