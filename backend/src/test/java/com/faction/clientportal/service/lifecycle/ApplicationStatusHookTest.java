package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.CreateApplicationRequest;
import com.faction.clientportal.dto.CreateAssessmentRequest;
import com.faction.clientportal.dto.UpdateApplicationRequest;
import com.faction.clientportal.exception.ApplicationLockedException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.PermissionResource;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.ReportTemplateRepository;
import com.faction.clientportal.service.JwtService;
import com.faction.clientportal.service.ApplicationService;
import com.faction.clientportal.service.AssessmentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The generic status hook and lock check, driven through test-configured beans. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ApplicationStatusHookTest.Beans.class)
class ApplicationStatusHookTest extends TestContainersConfig {

    record Call(ApplicationStatus from, ApplicationStatus to, ApplicationStatusHook.StatusChangeSource source) {}

    static class RecordingHook implements ApplicationStatusHook {
        final List<Call> calls = new CopyOnWriteArrayList<>();
        volatile boolean veto;

        @Override
        public void beforeStatusChange(Application application, ApplicationStatus from, ApplicationStatus to,
                                       Authentication authentication, StatusChangeSource source) {
            calls.add(new Call(from, to, source));
            if (veto) throw new AccessDeniedException("vetoed");
        }
    }

    static class SettableLock implements ApplicationLockCheck {
        final Set<String> locked = new HashSet<>();

        @Override
        public boolean isLocked(String applicationId) {
            return locked.contains(applicationId);
        }
    }

    /** Primary, so they win over an overlay's own hook and lock when the paid edition re-runs this suite. */
    @TestConfiguration
    static class Beans {
        @Bean @Primary RecordingHook recordingHook() { return new RecordingHook(); }
        @Bean @Primary SettableLock settableLock() { return new SettableLock(); }
    }

    @Autowired private RecordingHook hook;
    @Autowired private SettableLock lock;
    @Autowired private ApplicationService applicationService;
    @Autowired private AssessmentService assessmentService;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private AssessmentTypeRepository assessmentTypeRepository;
    @Autowired private ReportTemplateRepository reportTemplateRepository;
    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void reset() {
        hook.calls.clear();
        hook.veto = false;
        lock.locked.clear();
    }

    private Application app(ApplicationStatus status) {
        return applicationRepository.save(Application.builder()
                .name("App " + UUID.randomUUID()).status(status)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private UpdateApplicationRequest update(String name, ApplicationStatus status) {
        UpdateApplicationRequest r = new UpdateApplicationRequest();
        r.setName(name);
        r.setStatus(status);
        return r;
    }

    @Test
    void hookCalledOnStatusChangeWithFromAndTo() {
        Application a = app(ApplicationStatus.PRODUCTION);

        applicationService.updateApplication(a.getId(), update(a.getName(), ApplicationStatus.DECOMMISSIONED), "u");

        assertThat(hook.calls).containsExactly(new Call(ApplicationStatus.PRODUCTION,
                ApplicationStatus.DECOMMISSIONED, ApplicationStatusHook.StatusChangeSource.EDIT));
        assertThat(applicationRepository.findById(a.getId()).orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.DECOMMISSIONED);
    }

    @Test
    void hookNotCalledWhenStatusUnchanged() {
        Application a = app(ApplicationStatus.PRODUCTION);

        applicationService.updateApplication(a.getId(), update("Renamed " + UUID.randomUUID(), ApplicationStatus.PRODUCTION), "u");

        assertThat(hook.calls).isEmpty();
    }

    @Test
    void hookVetoAbortsSaveAndNothingChanges() throws Exception {
        Application a = app(ApplicationStatus.PRODUCTION);
        hook.veto = true;
        String token = jwtService.generateToken("tester",
                List.of(new SimpleGrantedAuthority("super_admin")));

        mockMvc.perform(put("/api/v1/applications/" + a.getId())
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(update("Changed", ApplicationStatus.DECOMMISSIONED))))
                .andExpect(status().isForbidden());

        assertThat(hook.calls).hasSize(1);
        Application reloaded = applicationRepository.findById(a.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo(a.getName());
        assertThat(reloaded.getStatus()).isEqualTo(ApplicationStatus.PRODUCTION);
    }

    @Test
    void hookCalledOnCreateWithNullFrom() {
        CreateApplicationRequest r = new CreateApplicationRequest();
        r.setName("Created " + UUID.randomUUID());
        r.setStatus(ApplicationStatus.PLANNED);

        applicationService.createApplication(r, "u");

        assertThat(hook.calls).containsExactly(new Call(null, ApplicationStatus.PLANNED,
                ApplicationStatusHook.StatusChangeSource.EDIT));
    }

    @Test
    void createAssessmentOnLockedApplicationReturns423() throws Exception {
        Application a = app(ApplicationStatus.DECOMMISSIONED);
        AssessmentType type = assessmentTypeRepository.save(AssessmentType.builder()
                .name("Pen Test " + UUID.randomUUID()).description("d").createdAt(LocalDateTime.now()).build());
        ReportTemplate template = reportTemplateRepository.save(ReportTemplate.builder()
                .name("T " + UUID.randomUUID()).description("d").assessmentTypeId(type.getId())
                .version(1).active(true).userDefinedFields(new ArrayList<>())
                .createdAt(LocalDateTime.now()).build());
        CreateAssessmentRequest request = CreateAssessmentRequest.builder()
                .name("Q3").applicationId(a.getId()).assessmentTypeId(type.getId())
                .reportTemplateId(template.getId())
                .startDate(LocalDateTime.now()).plannedEndDate(LocalDateTime.now().plusDays(7)).build();
        lock.locked.add(a.getId());

        assertThatThrownBy(() -> assessmentService.createAssessment(request, "u"))
                .isInstanceOf(ApplicationLockedException.class);

        String token = jwtService.generateToken("tester",
                List.of(new SimpleGrantedAuthority("super_admin")));
        mockMvc.perform(post("/api/v1/assessments")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("APPLICATION_LOCKED"))
                .andExpect(jsonPath("$.message").isNotEmpty());

        lock.locked.clear();
        assertThat(assessmentService.createAssessment(request, "u").getId()).isNotNull();
    }

    @Test
    void decommissionPermissionIsDefinedOnTheApplicationsResource() {
        // super_admin is a wildcard authority (not an enumerated list), so it needs no seeding;
        // the permission must exist so roles can be granted it.
        assertThat(Permission.fromString("applications:decommission"))
                .isEqualTo(Permission.APPLICATIONS_DECOMMISSION);
        assertThat(Permission.APPLICATIONS_DECOMMISSION.getDescription()).isEqualTo("Decommission applications");
    }

    @Test
    void purgePermissionExists() {
        assertThat(Permission.fromString("applications:purge")).isEqualTo(Permission.APPLICATIONS_PURGE);
        assertThat(Permission.APPLICATIONS_PURGE.getDescription()).isEqualTo("Permanently delete applications");
        assertThat(Permission.APPLICATIONS_PURGE.getResource()).isEqualTo(PermissionResource.APPLICATIONS);
    }
}
