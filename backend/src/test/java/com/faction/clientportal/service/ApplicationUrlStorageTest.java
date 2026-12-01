package com.faction.clientportal.service;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.ApplicationUrlDto;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationUrl;
import com.faction.clientportal.repository.ApplicationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * An application's URL entries against a real database: the stored JSON of each entry, both as
 * older rows hold it and as a save writes it.
 */
@SpringBootTest
@ActiveProfiles("test")
class ApplicationUrlStorageTest extends TestContainersConfig {

    @Autowired private ApplicationService applicationService;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final List<String> created = new ArrayList<>();

    @AfterEach
    void removeCreated() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    @Test
    void entriesStoredWithoutThePrimaryKey_ReadTheFirstAsPrimary() {
        Application app = save("Older Stored App", new ApplicationUrl("placeholder", null));
        // As rows written before the flag existed hold them: no "primary" key at all.
        jdbcTemplate.update("UPDATE applications SET urls = CAST(? AS jsonb) WHERE id = ?",
                "[{\"url\":\"https://one.example.com\",\"title\":\"One\"},{\"url\":\"db01\",\"title\":null}]",
                app.getId());
        assertThat(storedKeys(app.getId())).containsExactlyInAnyOrder("url", "title");

        assertThat(applicationService.findById(app.getId()).getUrls())
                .extracting(ApplicationUrlDto::getUrl, ApplicationUrlDto::getPrimary)
                .containsExactly(
                        tuple("https://one.example.com", true),
                        tuple("db01", false));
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
