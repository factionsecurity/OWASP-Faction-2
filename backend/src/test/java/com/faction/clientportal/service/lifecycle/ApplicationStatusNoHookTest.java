package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.UpdateApplicationRequest;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.service.ApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.faction.clientportal.edition.CommunityOnly;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** With no hook bean installed (core on its own) a status is a plain label. */
@SpringBootTest
@CommunityOnly
@ActiveProfiles("test")
class ApplicationStatusNoHookTest extends TestContainersConfig {

    @Autowired private ApplicationService applicationService;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private ApplicationContext context;

    @Test
    void noHookBeanMeansPlainLabel() {
        assertThat(context.getBeansOfType(ApplicationStatusHook.class)).isEmpty();
        assertThat(context.getBeansOfType(ApplicationLockCheck.class)).isEmpty();
        Application a = applicationRepository.save(Application.builder().name("App " + UUID.randomUUID())
                .status(ApplicationStatus.PRODUCTION)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        UpdateApplicationRequest r = new UpdateApplicationRequest();
        r.setName(a.getName());
        r.setStatus(ApplicationStatus.DECOMMISSIONED);

        applicationService.updateApplication(a.getId(), r, "u");

        assertThat(applicationRepository.findById(a.getId()).orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }
}
