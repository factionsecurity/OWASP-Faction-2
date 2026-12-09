package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The risk-acceptance migration adds four columns to vulnerabilities. The test profile's create-drop
 * schema already has them (the entity defines them), so this drops them first to recreate the state
 * of an upgraded database, then runs the migration SQL against a pre-existing row.
 *
 * <p>All of it happens in one transaction that is rolled back (Postgres DDL is transactional). The
 * database is shared by every cached Spring context in the run; dropping and re-adding columns for
 * real changes the table's row type, and the other contexts' pooled connections then fail their next
 * query on it with "cached plan must not change result type" (seen as errors in whichever test
 * happened to run next).
 */
@SpringBootTest
@ActiveProfiles("test")
class RiskAcceptanceMigrationTest extends TestContainersConfig {

    private static final String MIGRATION = "db/migration/V20261209223015__vulnerability_risk_acceptance.sql";
    private static final List<String> COLUMNS = List.of(
            "exception_no_expiry", "exception_requested_by",
            "exception_requested_at", "exception_before_request");

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;

    @Test
    void addsTheColumnsToExistingRowsAndIsIdempotent() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            try {
                migrateInsideTransaction();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            } finally {
                status.setRollbackOnly();
            }
        });
    }

    private void migrateInsideTransaction() throws IOException {
        jdbcTemplate.update("DELETE FROM vulnerabilities");
        for (String column : COLUMNS) {
            jdbcTemplate.execute("ALTER TABLE vulnerabilities DROP COLUMN IF EXISTS " + column);
        }
        jdbcTemplate.update("INSERT INTO vulnerabilities (id, name, assessment_id) "
                + "VALUES ('pre-existing', 'Old finding', 'assessment-1')");

        for (int run = 1; run <= 2; run++) {
            runMigration();

            List<String> present = jdbcTemplate.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_name = 'vulnerabilities' "
                            + "AND column_name IN ('exception_no_expiry','exception_requested_by',"
                            + "'exception_requested_at','exception_before_request')", String.class);
            assertThat(present).containsExactlyInAnyOrderElementsOf(COLUMNS);

            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT exception_no_expiry, exception_requested_by, exception_requested_at, "
                            + "exception_before_request FROM vulnerabilities WHERE id = 'pre-existing'");
            assertThat(row.get("exception_no_expiry")).isEqualTo(false);
            assertThat(row.get("exception_requested_by")).isNull();
            assertThat(row.get("exception_requested_at")).isNull();
            assertThat(row.get("exception_before_request")).isNull();
        }
    }

    private void runMigration() throws IOException {
        jdbcTemplate.execute(new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8));
    }
}
