package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.service.ApplicationHostLookup.HostSummary;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The host lookup against a real database: one statement for a whole page of applications, and
 * the stored JSON of each entry, both as older rows hold it and as a save writes it.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationHostLookupStatementCountTest extends TestContainersConfig {

    @Autowired private ApplicationHostLookup lookup;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private final List<String> created = new ArrayList<>();

    @AfterEach
    void removeCreated() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    @Test
    void fiveHundredApplications_AreLookedUpInOneStatement() {
        List<Application> apps = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            apps.add(Application.builder()
                    .name(String.format(Locale.ROOT, "Statement Count App %03d", i))
                    .urls(new ArrayList<>(List.of(
                            new ApplicationUrl(String.format(Locale.ROOT, "https://app%03d.example.com", i), "Web"),
                            new ApplicationUrl(String.format(Locale.ROOT, "srv%03d", i), null, true),
                            new ApplicationUrl(String.format(Locale.ROOT, "db%03d", i), null))))
                    .build());
        }
        applicationRepository.saveAll(apps).forEach(a -> created.add(a.getId()));

        // Switched on for this test only, on the context the other tests share: enabling it by
        // property would start a context, and a connection pool, of its own.
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean wasEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        Map<String, HostSummary> result = null;
        long fewest = Long.MAX_VALUE;
        try {
            // Statistics are global: a background job's statement can land inside one window, so the
            // fewest of three calls is the lookup's own count. A per-row lookup would be 500 every time.
            for (int attempt = 0; attempt < 3; attempt++) {
                long before = statistics.getPrepareStatementCount();
                result = lookup.forApplications(created);
                fewest = Math.min(fewest, statistics.getPrepareStatementCount() - before);
            }
        } finally {
            statistics.setStatisticsEnabled(wasEnabled);
        }

        assertThat(fewest).isEqualTo(1);
        assertThat(result).hasSize(500);
        assertThat(result.get(created.get(7))).isEqualTo(new HostSummary("srv007", 3));
    }

    @Test
    void entriesStoredWithoutThePrimaryKey_ReadTheFirstAsPrimary() {
        Application app = save("Older Stored App", new ApplicationUrl("placeholder", null));
        // As rows written before the flag existed hold them: no "primary" key at all.
        jdbcTemplate.update("UPDATE applications SET urls = CAST(? AS jsonb) WHERE id = ?",
                "[{\"url\":\"https://one.example.com\",\"title\":\"One\"},{\"url\":\"db01\",\"title\":null}]",
                app.getId());
        assertThat(storedKeys(app.getId())).containsExactlyInAnyOrder("url", "title");

        assertThat(lookup.forApplications(List.of(app.getId())))
                .containsEntry(app.getId(), new HostSummary("https://one.example.com", 2));
        assertThat(applicationRepository.findById(app.getId()).orElseThrow().getUrls())
                .extracting(ApplicationUrl::isPrimary)
                .containsExactly(false, false);
    }

    @Test
    void savedEntries_StoreOnlyUrlTitleAndPrimary() {
        Application app = save("Freshly Saved App",
                new ApplicationUrl("https://app.example.com", "Web"),
                new ApplicationUrl("srv01", null, true));

        // No derived property may leak into the column, or every later read would carry it.
        assertThat(storedKeys(app.getId())).containsExactlyInAnyOrder("url", "title", "primary");
        assertThat(jdbcTemplate.queryForList(
                "SELECT e ->> 'primary' FROM applications, jsonb_array_elements(urls) e WHERE id = ?",
                String.class, app.getId()))
                .containsExactly("false", "true");
    }

    private Application save(String name, ApplicationUrl... entries) {
        Application app = applicationRepository.save(Application.builder()
                .name(name).urls(new ArrayList<>(List.of(entries))).build());
        created.add(app.getId());
        return app;
    }

    /** Every key any stored entry of the application has, read from the raw column. */
    private List<String> storedKeys(String applicationId) {
        return jdbcTemplate.queryForList("""
                SELECT DISTINCT k FROM applications, jsonb_array_elements(urls) e, jsonb_object_keys(e) k
                WHERE id = ?""", String.class, applicationId);
    }
}
