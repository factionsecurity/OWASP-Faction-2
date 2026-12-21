package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.ApplicationConnection;
import com.faction.clientportal.model.Vulnerability;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every entity in the running context that holds an application, assessment, finding, retest or
 * notebook id must be deleted by the purge (core or a participant) or excluded with a reason.
 * Runs against whatever entities the context has, so an overlay build checks its own too.
 */
@SpringBootTest
@ActiveProfiles("test")
class PurgeCompletenessTest extends TestContainersConfig {

    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired ApplicationPurgeService purgeService;

    @Test
    void everyEntityHoldingAPurgedIdIsHandledOrExcluded() {
        List<String> offenders = PurgeCompleteness.unhandled(
                entityManagerFactory.getMetamodel(), purgeService.handledEntities(), ApplicationPurgeService.EXCLUDED);

        assertThat(offenders)
                .as("Entities that hold an application/assessment/finding/retest/notebook id but are neither "
                        + "deleted by ApplicationPurgeService (or a participant) nor in EXCLUDED")
                .isEmpty();
    }

    @Test
    void checkFlagsAnUnhandledEntity() {
        Set<Class<?>> handled = new java.util.HashSet<>(purgeService.handledEntities());
        handled.remove(Vulnerability.class);
        handled.remove(ApplicationConnection.class);

        List<String> offenders = PurgeCompleteness.unhandled(
                entityManagerFactory.getMetamodel(), handled, ApplicationPurgeService.EXCLUDED);

        assertThat(offenders).anyMatch(o -> o.startsWith(Vulnerability.class.getName()) && o.contains("assessmentId"));
        assertThat(offenders).anyMatch(o -> o.startsWith(ApplicationConnection.class.getName())
                && o.contains("sourceApplicationId") && o.contains("targetApplicationId"));
    }

    @Test
    void exclusionsSilenceTheCheck() {
        Set<Class<?>> handled = new java.util.HashSet<>(purgeService.handledEntities());
        handled.remove(Vulnerability.class);

        List<String> offenders = PurgeCompleteness.unhandled(entityManagerFactory.getMetamodel(), handled,
                Map.of(Vulnerability.class, "test"));

        assertThat(offenders).noneMatch(o -> o.startsWith(Vulnerability.class.getName()));
    }
}
