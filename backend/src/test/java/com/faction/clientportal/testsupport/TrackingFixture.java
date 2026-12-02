package com.faction.clientportal.testsupport;

import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.model.VulnerabilitySla;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentWorkflowRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.SlaService;
import org.springframework.context.ApplicationContext;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Seeds the thirteen findings that pin the tracked / status-group / SLA-state / exception-state
 * definitions, inside one organization. Each finding's stored {@code due_at} is what the app would
 * compute ({@link SlaService#refresh} before saving), since Outside / Within SLA read it.
 *
 * <p>Workflow A has SLAs HIGH 60/30, MEDIUM 365/300, LOW 400/30 (no CRITICAL, no INFORMATIONAL);
 * workflow B has HIGH 60/30 only. Workflow A's application sits in a sub-organization; B's does not.
 * Workflow ids are unique per seeding, so several seedings can share a database.
 *
 * <p>A plain helper, not a bean: build it from the test's context with {@link #TrackingFixture(ApplicationContext)}.
 */
public final class TrackingFixture {

    /** What one seeding created. {@code vulnerabilityIds} is keyed by finding name, in seeding order. */
    public record Seeded(String organizationId,
                         String subOrganizationId,
                         String workflowAId,
                         String workflowBId,
                         String applicationAId,
                         String applicationBId,
                         String assessmentAId,
                         String assessmentBId,
                         Map<String, String> vulnerabilityIds) {

        public List<String> names() {
            return List.copyOf(vulnerabilityIds.keySet());
        }
    }

    public static final String OPEN_WITHIN = "open-within";
    public static final String OPEN_OUTSIDE = "open-outside";
    public static final String PAST_DUE_STATUS = "past-due-status";
    public static final String CLOSED_BY_STATUS = "closed-by-status";
    public static final String CLOSED_BY_DATE = "closed-by-date";
    public static final String EXC_ACTIVE_FAR = "exc-active-far";
    public static final String EXC_NO_EXPIRY = "exc-no-expiry";
    public static final String EXC_EXPIRING = "exc-expiring";
    public static final String EXC_EXPIRED = "exc-expired";
    public static final String INFO_UNTRACKED = "info-untracked";
    public static final String LOW_UNTRACKED_IN_B = "low-untracked-in-b";
    public static final String HIGH_TRACKED_IN_B = "high-tracked-in-b";
    public static final String NEVER_OPENED = "never-opened";

    private final AssessmentWorkflowRepository workflowRepository;
    private final OrganizationRepository organizationRepository;
    private final SubOrganizationRepository subOrganizationRepository;
    private final ApplicationRepository applicationRepository;
    private final AssessmentRepository assessmentRepository;
    private final VulnerabilityRepository vulnerabilityRepository;
    private final SlaService slaService;

    public TrackingFixture(ApplicationContext context) {
        this.workflowRepository = context.getBean(AssessmentWorkflowRepository.class);
        this.organizationRepository = context.getBean(OrganizationRepository.class);
        this.subOrganizationRepository = context.getBean(SubOrganizationRepository.class);
        this.applicationRepository = context.getBean(ApplicationRepository.class);
        this.assessmentRepository = context.getBean(AssessmentRepository.class);
        this.vulnerabilityRepository = context.getBean(VulnerabilityRepository.class);
        this.slaService = context.getBean(SlaService.class);
    }

    /** A new organization with a unique name. */
    public Organization organization(String namePrefix) {
        return organizationRepository.save(Organization.builder()
                .name(namePrefix + "-" + UUID.randomUUID())
                .build());
    }

    /** Seeds into a new organization. */
    public Seeded seed() {
        return seed(organization("Tracking Org").getId());
    }

    /** Seeds the two workflows, their assessments and the thirteen findings into {@code organizationId}. */
    public Seeded seed(String organizationId) {
        ensureDefaultWorkflow();
        String suffix = UUID.randomUUID().toString();
        LocalDateTime created = LocalDateTime.now();

        AssessmentWorkflow workflowA = workflowRepository.save(AssessmentWorkflow.builder()
                .id("tracking-a-" + suffix).name("Tracking A " + suffix)
                .vulnerabilitySlas(new ArrayList<>(List.of(
                        new VulnerabilitySla("HIGH", 60, 30),
                        new VulnerabilitySla("MEDIUM", 365, 300),
                        new VulnerabilitySla("LOW", 400, 30))))
                .createdAt(created).updatedAt(created)
                .build());
        AssessmentWorkflow workflowB = workflowRepository.save(AssessmentWorkflow.builder()
                .id("tracking-b-" + suffix).name("Tracking B " + suffix)
                .vulnerabilitySlas(new ArrayList<>(List.of(new VulnerabilitySla("HIGH", 60, 30))))
                .createdAt(created).updatedAt(created)
                .build());

        SubOrganization subOrg = subOrganizationRepository.save(SubOrganization.builder()
                .organizationId(organizationId)
                .name("Division-" + suffix)
                .createdAt(created).updatedAt(created)
                .build());
        Application appA = applicationRepository.save(Application.builder()
                .name("Tracking App A-" + suffix).organizationId(organizationId)
                .subOrganizationId(subOrg.getId())
                .build());
        Application appB = applicationRepository.save(Application.builder()
                .name("Tracking App B-" + suffix).organizationId(organizationId)
                .build());

        String a = assessment(organizationId, appA.getId(), workflowA.getId(), "Tracking A " + suffix);
        String b = assessment(organizationId, appB.getId(), workflowB.getId(), "Tracking B " + suffix);

        LocalDateTime now = LocalDateTime.now();
        Map<String, String> ids = new LinkedHashMap<>();
        ids.put(OPEN_WITHIN, save(finding(a, OPEN_WITHIN, VulnerabilitySeverity.HIGH, "Open", now.minusDays(10))));
        ids.put(OPEN_OUTSIDE, save(finding(a, OPEN_OUTSIDE, VulnerabilitySeverity.HIGH, "Open", now.minusDays(90))));
        ids.put(PAST_DUE_STATUS, save(finding(a, PAST_DUE_STATUS, VulnerabilitySeverity.MEDIUM, "Past Due", now.minusDays(400))));
        ids.put(CLOSED_BY_STATUS, save(finding(a, CLOSED_BY_STATUS, VulnerabilitySeverity.LOW, "Closed", now.minusDays(30))));
        Vulnerability closedByDate = finding(a, CLOSED_BY_DATE, VulnerabilitySeverity.LOW, "Open", now.minusDays(30));
        closedByDate.setClosedAt(now.minusDays(2));
        ids.put(CLOSED_BY_DATE, save(closedByDate));
        ids.put(EXC_ACTIVE_FAR, save(exception(a, EXC_ACTIVE_FAR, VulnerabilitySeverity.HIGH, now.plusDays(200))));
        ids.put(EXC_NO_EXPIRY, save(exception(a, EXC_NO_EXPIRY, VulnerabilitySeverity.MEDIUM, null)));
        ids.put(EXC_EXPIRING, save(exception(a, EXC_EXPIRING, VulnerabilitySeverity.HIGH, now.plusDays(10))));
        ids.put(EXC_EXPIRED, save(exception(a, EXC_EXPIRED, VulnerabilitySeverity.LOW, now.minusDays(5))));
        ids.put(INFO_UNTRACKED, save(finding(a, INFO_UNTRACKED, VulnerabilitySeverity.INFORMATIONAL, "Open", now.minusDays(10))));
        ids.put(LOW_UNTRACKED_IN_B, save(finding(b, LOW_UNTRACKED_IN_B, VulnerabilitySeverity.LOW, "Open", now.minusDays(10))));
        ids.put(HIGH_TRACKED_IN_B, save(finding(b, HIGH_TRACKED_IN_B, VulnerabilitySeverity.HIGH, "Open", now.minusDays(1))));
        ids.put(NEVER_OPENED, save(finding(a, NEVER_OPENED, VulnerabilitySeverity.HIGH, "Open", null)));

        return new Seeded(organizationId, subOrg.getId(), workflowA.getId(), workflowB.getId(),
                appA.getId(), appB.getId(), a, b, Collections.unmodifiableMap(ids));
    }

    /** Saves an assessment on {@code workflowId} in the organization; returns its id. */
    public String assessment(String organizationId, String applicationId, String workflowId, String name) {
        return assessmentRepository.save(Assessment.builder()
                .name(name)
                .applicationId(applicationId)
                .assessmentTypeId("type-1")
                .organizationId(organizationId)
                .workflowId(workflowId)
                .status("Testing")
                .createdAt(LocalDateTime.now())
                .build()).getId();
    }

    /** An unsaved finding; pass it to {@link #save} so its SLA dates are computed. */
    public Vulnerability finding(String assessmentId, String name, VulnerabilitySeverity severity,
                                 String status, LocalDateTime openedAt) {
        LocalDateTime now = LocalDateTime.now();
        return Vulnerability.builder()
                .name(name)
                .severity(severity)
                .assessmentId(assessmentId)
                .order(0)
                .status(status)
                .openedAt(openedAt)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    /** Computes the stored SLA dates as every real write does, then saves; returns the id. */
    public String save(Vulnerability v) {
        slaService.refresh(v);
        return vulnerabilityRepository.save(v).getId();
    }

    private Vulnerability exception(String assessmentId, String name, VulnerabilitySeverity severity,
                                    LocalDateTime expiry) {
        Vulnerability v = finding(assessmentId, name, severity, "Exception", LocalDateTime.now().minusDays(20));
        v.setExceptionExpiryDate(expiry);
        return v;
    }

    /** SlaService resolves through the workflow catalog, which needs a Default Workflow to exist. */
    private void ensureDefaultWorkflow() {
        if (!workflowRepository.existsById(AssessmentWorkflow.DEFAULT_ID)) {
            workflowRepository.save(AssessmentWorkflow.defaultWorkflowBuilder().build());
        }
    }
}
