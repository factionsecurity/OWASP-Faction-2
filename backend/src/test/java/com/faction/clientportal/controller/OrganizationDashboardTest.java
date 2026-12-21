package com.faction.clientportal.controller;

import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.dto.OrganizationDashboardConfigDto;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.AssignedUser;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.repository.VulnerabilityRepositoryCustom.DashboardRow;
import com.faction.clientportal.repository.VulnerabilitySearchCriteria;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.service.JwtService;
import com.faction.clientportal.service.OrganizationDashboardConfigService;
import com.faction.clientportal.testsupport.TrackingFixture;
import com.faction.clientportal.testsupport.TrackingFixture.Seeded;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The organizational dashboard's summary: every count over the {@link TrackingFixture} findings, the
 * proof that each tile equals the total of the vulnerability list it links to, and the caller's scope.
 * Organization 1 holds the thirteen fixture findings; organization 2 one tracked open HIGH finding.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrganizationDashboardTest extends TestContainersConfig {

    private static final String SUMMARY = "/api/v1/organization-dashboard/summary";
    private static final String TYPES = "/api/v1/organization-dashboard/assessment-types";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtService jwtService;
    @Autowired private ApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private VulnerabilityRepository vulnerabilityRepository;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @Autowired private OrganizationDashboardConfigService dashboardConfig;

    private TrackingFixture fixture;
    private Seeded org1;
    private String org2Id;
    private String fixtureOrg2Assessment;
    private String allReader;

    /** The whole DTO for organization 1, as the brief fixes it. */
    private static final Expected ORG1 = new Expected(10, 4, 2, 4, 2, 2, 3, 1, 1,
            ordered("HIGH", 5, "MEDIUM", 2, "LOW", 3),
            2, ordered("LOW", 1, "INFORMATIONAL", 1));

    /**
     * Application A of organization 1 alone — also its sub-organization, which holds only that
     * application: every fixture finding except workflow B's two and the never-opened one.
     */
    private static final Expected APP_A = new Expected(9, 3, 2, 4, 1, 2, 3, 1, 1,
            ordered("HIGH", 4, "MEDIUM", 2, "LOW", 3),
            1, ordered("INFORMATIONAL", 1));

    private static final Expected ZERO = new Expected(0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of(), 0, Map.of());

    @BeforeEach
    void setUp() {
        fixture = new TrackingFixture(context);
        org1 = fixture.seed();
        org2Id = fixture.organization("Dashboard Org 2").getId();
        String org2Assessment = fixtureOrg2Assessment = fixture.assessment(org2Id, null, org1.workflowAId(), "Org 2 assessment");
        fixture.save(fixture.finding(org2Assessment, "org2-high-open", VulnerabilitySeverity.HIGH,
                "Open", LocalDateTime.now().minusDays(5)));
        allReader = token("all-reader-" + UUID.randomUUID(), Permission.VULNERABILITIES_READ_ALL);
    }

    /** Other suites share the database: the override is always back on when a test ends. */
    @AfterEach
    void exceptionsOverrideSlaAgain() {
        exceptionsOverrideSla(true);
    }

    private void exceptionsOverrideSla(boolean on) {
        OrganizationDashboardConfigDto current = dashboardConfig.get();
        dashboardConfig.update(new OrganizationDashboardConfigDto(
                current.showExceptions(), current.showPlannedRemediation(), on), null);
    }

    // ── the whole DTO ───────────────────────────────────────────────────────────

    @Test
    void organization1_countsEveryTile() throws Exception {
        Expected dto = summary(allReader, "organizationIds", org1.organizationId());

        assertThat(dto).isEqualTo(ORG1);
        assertBreakdownsAddUp(dto);
    }

    @Test
    void findingWithNoSeverity_isNotCounted_underNone_andTheBreakdownAddsUp() throws Exception {
        String org = fixture.organization("No Severity Org").getId();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "No severity");
        fixture.save(fixture.finding(assessment, "no-severity", null, "Open", LocalDateTime.now().minusDays(3)));
        fixture.save(fixture.finding(assessment, "info", VulnerabilitySeverity.INFORMATIONAL, "Open",
                LocalDateTime.now().minusDays(3)));
        fixture.save(fixture.finding(assessment, "high", VulnerabilitySeverity.HIGH, "Open",
                LocalDateTime.now().minusDays(3)));

        String body = summaryBody(allReader, "organizationIds", org);
        Expected dto = read(body);
        Map<String, Object> notCounted = JsonPath.read(body, "$.data.notCountedBySeverity");

        assertThat(dto.notCounted()).isEqualTo(2);
        assertThat(dto.notCountedBySeverity()).containsEntry("NONE", 1L);
        assertThat(notCounted.keySet()).containsExactly("INFORMATIONAL", "NONE");
        assertThat(dto.total()).isEqualTo(1);
        assertBreakdownsAddUp(dto);
        // The note's link (tracked=false) lists the finding with no severity too.
        assertThat(listTotal(org, "tracked", "false", "includeClosed", "true")).isEqualTo(dto.notCounted());
    }

    @Test
    void severityMaps_areInSeverityOrder_andOmitSeveritiesWithNoFindings() throws Exception {
        String body = summaryBody(allReader, "organizationIds", org1.organizationId());
        Map<String, Object> severities = JsonPath.read(body, "$.data.severities");
        Map<String, Object> notCounted = JsonPath.read(body, "$.data.notCountedBySeverity");

        assertThat(severities.keySet()).containsExactly("HIGH", "MEDIUM", "LOW");
        assertThat(notCounted.keySet()).containsExactly("LOW", "INFORMATIONAL");
    }

    // ── each tile equals the list it links to ──────────────────────────────────

    @Test
    void everyTile_equalsTheTotalOfTheListItLinksTo() throws Exception {
        String org = org1.organizationId();
        Expected dto = summary(allReader, "organizationIds", org);

        assertEveryTileEqualsItsList(org, dto);
        // The tiles are not vacuous: every count above was checked against a list that has rows.
        assertThat(dto).isEqualTo(ORG1);
    }

    /** Each tile against the list it links to; {@code org} null = the list unfiltered, as the tile was. */
    private void assertEveryTileEqualsItsList(String org, Expected dto) throws Exception {
        assertThat(listTotal(org, "tracked", "true", "includeClosed", "true")).isEqualTo(dto.total());
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN")).isEqualTo(dto.open());
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "CLOSED")).isEqualTo(dto.closed());
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "EXCEPTION")).isEqualTo(dto.exceptions());
        assertThat(listTotal(org, "tracked", "true", "slaState", "WITHIN")).isEqualTo(dto.withinSla());
        assertThat(listTotal(org, "tracked", "true", "slaState", "OUTSIDE")).isEqualTo(dto.outsideSla());
        assertThat(listTotal(org, "tracked", "true", "exceptionState", "ACTIVE")).isEqualTo(dto.exceptionActive());
        assertThat(listTotal(org, "tracked", "true", "exceptionState", "EXPIRING")).isEqualTo(dto.exceptionExpiring());
        assertThat(listTotal(org, "tracked", "true", "exceptionState", "EXPIRED")).isEqualTo(dto.exceptionExpired());
        assertThat(listTotal(org, "tracked", "false", "includeClosed", "true")).isEqualTo(dto.notCounted());
        for (VulnerabilitySeverity severity : VulnerabilitySeverity.values()) {
            long tile = dto.severities().getOrDefault(severity.name(), 0L);
            assertThat(listTotal(org, "tracked", "true", "includeClosed", "true", "severities", severity.name()))
                    .as("severity %s", severity).isEqualTo(tile);
        }
    }

    /** The severity maps break their totals down exactly. */
    private static void assertBreakdownsAddUp(Expected dto) {
        assertThat(dto.severities().values().stream().mapToLong(Long::longValue).sum())
                .as("severities sum to total").isEqualTo(dto.total());
        assertThat(dto.notCountedBySeverity().values().stream().mapToLong(Long::longValue).sum())
                .as("notCountedBySeverity sums to notCounted").isEqualTo(dto.notCounted());
    }

    // ── the repository forces closed findings in ───────────────────────────────

    @Test
    void dashboardCounts_countsClosedFindings_evenWhenTheCriteriaHideThem() {
        var criteria = VulnerabilitySearchCriteria.builder()
                .organizationIds(List.of(org1.organizationId()))
                .includeClosed(false)
                .build();

        long closed = vulnerabilityRepository.dashboardCounts(criteria).stream()
                .filter(DashboardRow::tracked).mapToLong(DashboardRow::closed).sum();

        assertThat(closed).isEqualTo(ORG1.closed()).isPositive();
    }

    // ── scope ───────────────────────────────────────────────────────────────────

    @Test
    void organizationUser_withNoFilter_getsTheirOrganizationsNumbers() throws Exception {
        String orgUser = externalUser(org1.organizationId(), Permission.VULNERABILITIES_READ_ORG);

        assertThat(summary(orgUser)).isEqualTo(ORG1);
    }

    @Test
    void organizationUser_askingForAnotherOrganization_getsZerosNeverItsCount() throws Exception {
        String orgUser = externalUser(org1.organizationId(), Permission.VULNERABILITIES_READ_ORG);

        assertThat(summary(orgUser, "organizationIds", org2Id)).isEqualTo(ZERO);
    }

    @Test
    void applicationOwner_getsOnlyTheirApplicationsFindings() throws Exception {
        User owner = externalUserEntity(org1.organizationId());
        Application appA = applicationRepository.findById(org1.applicationAId()).orElseThrow();
        appA.setAssignedUsers(new ArrayList<>(List.of(AssignedUser.builder()
                .userId(owner.getId()).displayName("Owner").email(owner.getEmail())
                .accessLevel("READ").build())));
        applicationRepository.save(appA);
        String ownerToken = token(owner.getUsername(), Permission.VULNERABILITIES_READ_OWNED);

        assertThat(summary(ownerToken)).isEqualTo(APP_A);
    }

    @Test
    void allReader_withNoFilter_getsEveryFinding_tileForTileWithTheUnfilteredList() throws Exception {
        // Unfiltered, the all-reader sees whatever other suites left in the database too, so compare
        // against the unfiltered list rather than fixed numbers — and touch no one else's data.
        Expected all = summary(allReader);

        assertEveryTileEqualsItsList(null, all);
        assertBreakdownsAddUp(all);
        assertThat(all.total()).isGreaterThanOrEqualTo(11);
    }

    @Test
    void allReader_askingForBothOrganizations_getsBoth() throws Exception {
        Expected both = summary(allReader, "organizationIds", org1.organizationId() + "," + org2Id);

        assertThat(both.total()).isEqualTo(11);
        assertThat(both.open()).isEqualTo(5);
        assertThat(both.withinSla()).isEqualTo(3);
        assertThat(both.severities()).containsExactly(Map.entry("HIGH", 6L), Map.entry("MEDIUM", 2L),
                Map.entry("LOW", 3L));
        assertThat(both.notCounted()).isEqualTo(2);
    }

    @Test
    void organizationUser_whoseOrganizationHasNoFindings_getsAllZeros() throws Exception {
        String emptyOrg = fixture.organization("Empty Org").getId();
        String orgUser = externalUser(emptyOrg, Permission.VULNERABILITIES_READ_ORG);

        String body = summaryBody(orgUser);
        assertThat(read(body)).isEqualTo(ZERO);
        Map<String, Object> severities = JsonPath.read(body, "$.data.severities");
        Map<String, Object> notCounted = JsonPath.read(body, "$.data.notCountedBySeverity");
        assertThat(severities).isEmpty();
        assertThat(notCounted).isEmpty();
    }

    @Test
    void subOrganizationId_narrowsToTheSubOrganizationsApplications() throws Exception {
        assertThat(summary(allReader, "organizationIds", org1.organizationId(),
                "subOrganizationId", org1.subOrganizationId())).isEqualTo(APP_A);
    }

    // ── assessment types ────────────────────────────────────────────────────────

    private void retype(String assessmentId, String typeId) {
        jdbcTemplate.update("UPDATE assessments SET assessment_type_id = ? WHERE id = ?", typeId, assessmentId);
    }

    @Test
    void summaryNarrowsByAssessmentType() throws Exception {
        String org = org1.organizationId();
        retype(org1.assessmentBId(), "type-b");

        Expected typeB = summary(allReader, "organizationIds", org, "assessmentTypeIds", "type-b");
        Expected typeA = summary(allReader, "organizationIds", org, "assessmentTypeIds", "type-1");
        Expected both = summary(allReader, "organizationIds", org, "assessmentTypeIds", "type-1,type-b");

        assertThat(typeB.total()).isEqualTo(1);
        assertThat(typeA.total()).isEqualTo(ORG1.total() - 1);
        assertThat(both).isEqualTo(ORG1);
        assertThat(summary(allReader, "organizationIds", org, "assessmentTypeIds", "no-such-type")).isEqualTo(ZERO);
        // Combined with an organization filter: organization 2 holds none of type-b.
        assertThat(summary(allReader, "organizationIds", org2Id, "assessmentTypeIds", "type-b")).isEqualTo(ZERO);
        assertThat(summary(allReader, "organizationIds", org2Id, "assessmentTypeIds", "type-1").total()).isEqualTo(1);
        // Each count still equals the list it links to.
        assertThat(listTotal(org, "tracked", "true", "includeClosed", "true", "assessmentTypeIds", "type-b"))
                .isEqualTo(typeB.total());
    }

    @Test
    void assessmentTypeFilterNeverWidensScope() throws Exception {
        retype(fixtureOrg2Assessment, "org2-only-type");
        String orgUser = externalUser(org1.organizationId(), Permission.VULNERABILITIES_READ_ORG);

        assertThat(summary(orgUser, "assessmentTypeIds", "org2-only-type")).isEqualTo(ZERO);
        assertThat(summary(orgUser, "organizationIds", org2Id, "assessmentTypeIds", "org2-only-type")).isEqualTo(ZERO);
    }

    // ── assessment types with data ──────────────────────────────────────────────

    private List<String> typeIds(String token, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(TYPES).header("Authorization", "Bearer " + token);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        String body = mockMvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data");
    }

    @Test
    void assessmentTypesWithDataAreListed() throws Exception {
        String typeB = "type-b-" + UUID.randomUUID();
        String typeX = "type-x-" + UUID.randomUUID();
        String ghostDeleted = "ghost-deleted-" + UUID.randomUUID();
        String ghostUnopened = "ghost-unopened-" + UUID.randomUUID();
        retype(org1.assessmentBId(), typeB);
        retype(fixtureOrg2Assessment, typeX);
        // Types whose only findings are deleted or never opened do not count as having data.
        LocalDateTime opened = LocalDateTime.now().minusDays(5);
        String deletedAssessment = fixture.assessment(org1.organizationId(), null, org1.workflowAId(), "Ghost deleted");
        retype(deletedAssessment, ghostDeleted);
        String deletedFinding = fixture.save(fixture.finding(deletedAssessment, "deleted", VulnerabilitySeverity.HIGH, "Open", opened));
        jdbcTemplate.update("UPDATE vulnerabilities SET deleted_at = now() WHERE id = ?", deletedFinding);
        String unopenedAssessment = fixture.assessment(org1.organizationId(), null, org1.workflowAId(), "Ghost unopened");
        retype(unopenedAssessment, ghostUnopened);
        fixture.save(fixture.finding(unopenedAssessment, "unopened", VulnerabilitySeverity.HIGH, "Open", null));

        assertThat(typeIds(allReader)).contains("type-1", typeB, typeX)
                .doesNotContain(ghostDeleted, ghostUnopened);
        assertThat(typeIds(allReader, "organizationIds", org1.organizationId()))
                .containsExactlyInAnyOrder("type-1", typeB);
        assertThat(typeIds(allReader, "organizationIds", org2Id)).containsExactly(typeX);
        assertThat(typeIds(allReader, "organizationIds", org1.organizationId() + "," + org2Id))
                .containsExactlyInAnyOrder("type-1", typeB, typeX);
        // The sub-organization holds only application A's findings, none of type B.
        assertThat(typeIds(allReader, "organizationIds", org1.organizationId(),
                "subOrganizationId", org1.subOrganizationId())).containsExactly("type-1");
        // Type, application and date filters have no effect.
        assertThat(typeIds(allReader, "organizationIds", org1.organizationId(),
                "assessmentTypeIds", typeB, "applicationIds", org1.applicationAId(),
                "openedFrom", "2000-01-01T00:00:00", "openedTo", "2000-01-02T00:00:00"))
                .containsExactlyInAnyOrder("type-1", typeB);
    }

    @Test
    void assessmentTypeListNeverLeaksOutOfScope() throws Exception {
        String typeX = "type-x-" + UUID.randomUUID();
        retype(fixtureOrg2Assessment, typeX);
        String orgUser = externalUser(org1.organizationId(), Permission.VULNERABILITIES_READ_ORG);

        assertThat(typeIds(orgUser)).contains("type-1").doesNotContain(typeX);
        assertThat(typeIds(orgUser, "organizationIds", org2Id)).isEmpty();
        assertThat(typeIds(orgUser, "organizationIds", org1.organizationId() + "," + org2Id))
                .contains("type-1").doesNotContain(typeX);
    }

    // ── applications ────────────────────────────────────────────────────────────

    @Test
    void summaryNarrowsByApplication() throws Exception {
        String org = org1.organizationId();
        String appA = org1.applicationAId();
        String appB = org1.applicationBId();

        Expected a = summary(allReader, "organizationIds", org, "applicationIds", appA);
        Expected b = summary(allReader, "organizationIds", org, "applicationIds", appB);
        Expected both = summary(allReader, "organizationIds", org, "applicationIds", appA + "," + appB);

        assertThat(a).isEqualTo(APP_A);
        assertThat(b.total()).isEqualTo(1);
        assertThat(both).isEqualTo(ORG1);
        assertThat(summary(allReader, "organizationIds", org, "applicationIds", "no-such-app")).isEqualTo(ZERO);
        // Combined with an organization filter: organization 2 holds neither application.
        assertThat(summary(allReader, "organizationIds", org2Id, "applicationIds", appA)).isEqualTo(ZERO);
        // The counts still equal the lists they link to.
        assertThat(listTotal(org, "tracked", "true", "includeClosed", "true", "applicationIds", appA))
                .isEqualTo(a.total());
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "applicationIds", appA + "," + appB))
                .isEqualTo(both.open());
    }

    @Test
    void applicationFilterNeverWidensScope() throws Exception {
        String orgUser = externalUser(org1.organizationId(), Permission.VULNERABILITIES_READ_ORG);
        String org2App = applicationRepository.save(Application.builder()
                .name("Org 2 App " + UUID.randomUUID()).organizationId(org2Id).build()).getId();
        jdbcTemplate.update("UPDATE assessments SET application_id = ? WHERE id = ?", org2App, fixtureOrg2Assessment);

        // Control: the filter does find the application for someone who may read organization 2.
        assertThat(summary(allReader, "organizationIds", org2Id, "applicationIds", org2App).total()).isEqualTo(1);
        assertThat(summary(orgUser, "applicationIds", org2App)).isEqualTo(ZERO);
        assertThat(summary(orgUser, "organizationIds", org2Id, "applicationIds", org2App)).isEqualTo(ZERO);
    }

    // ── opened date ─────────────────────────────────────────────────────────────

    @Test
    void summaryNarrowsByOpenedDate() throws Exception {
        String org = fixture.organization("Opened Date Org").getId();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Opened dates");
        for (var entry : List.of(
                Map.entry("before", LocalDateTime.of(2025, 1, 10, 12, 0, 0)),
                Map.entry("at-from", LocalDateTime.of(2025, 6, 1, 0, 0, 0)),
                Map.entry("inside", LocalDateTime.of(2025, 6, 15, 12, 0, 0)),
                Map.entry("at-to", LocalDateTime.of(2025, 6, 30, 23, 59, 59)),
                Map.entry("after", LocalDateTime.of(2025, 7, 1, 0, 0, 0)))) {
            fixture.save(fixture.finding(assessment, entry.getKey(), VulnerabilitySeverity.HIGH, "Open",
                    entry.getValue()));
        }

        Expected all = summary(allReader, "organizationIds", org);
        Expected range = summary(allReader, "organizationIds", org,
                "openedFrom", "2025-06-01T00:00:00", "openedTo", "2025-06-30T23:59:59");
        Expected fromOnly = summary(allReader, "organizationIds", org, "openedFrom", "2025-06-15T12:00:00");
        Expected toOnly = summary(allReader, "organizationIds", org, "openedTo", "2025-06-01T00:00:00");

        assertThat(all.total()).isEqualTo(5);
        assertThat(range.total()).isEqualTo(3);
        assertThat(fromOnly.total()).isEqualTo(3);
        assertThat(toOnly.total()).isEqualTo(2);
        assertThat(listTotal(org, "tracked", "true", "includeClosed", "true",
                "openedFrom", "2025-06-01T00:00:00", "openedTo", "2025-06-30T23:59:59")).isEqualTo(range.total());
        assertThat(listTotal(org, "tracked", "true", "includeClosed", "true", "openedFrom", "2025-06-15T12:00:00"))
                .isEqualTo(fromOnly.total());
    }

    // ── open-only severities ────────────────────────────────────────────────────

    @Test
    void openSeveritiesCountOnlyOpenTrackedFindings() throws Exception {
        String org = fixture.organization("Open Severities Org").getId();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Open severities");
        LocalDateTime opened = LocalDateTime.now().minusDays(5);
        fixture.save(fixture.finding(assessment, "high-open", VulnerabilitySeverity.HIGH, "Open", opened));
        fixture.save(fixture.finding(assessment, "high-open-2", VulnerabilitySeverity.HIGH, "Open", opened));
        fixture.save(fixture.finding(assessment, "high-closed", VulnerabilitySeverity.HIGH, "Closed", opened));
        Vulnerability excepted = fixture.finding(assessment, "high-excepted", VulnerabilitySeverity.HIGH,
                "Exception", opened);
        excepted.setExceptionExpiryDate(LocalDateTime.now().plusDays(100));
        fixture.save(excepted);
        fixture.save(fixture.finding(assessment, "medium-closed", VulnerabilitySeverity.MEDIUM, "Closed", opened));
        // The fixture workflow sets no SLA for INFORMATIONAL: open, but not tracked.
        fixture.save(fixture.finding(assessment, "info-open", VulnerabilitySeverity.INFORMATIONAL, "Open", opened));

        String body = summaryBody(allReader, "organizationIds", org);
        Map<String, Long> severities = counts(body, "severities");
        Map<String, Long> openSeverities = counts(body, "openSeverities");

        assertThat(severities).containsExactly(Map.entry("HIGH", 4L), Map.entry("MEDIUM", 1L));
        assertThat(openSeverities).containsExactly(Map.entry("HIGH", 2L));
        assertThat(openSeverities).doesNotContainKey("MEDIUM").doesNotContainKey("INFORMATIONAL");
        for (VulnerabilitySeverity severity : VulnerabilitySeverity.values()) {
            assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "severities", severity.name()))
                    .as("open %s", severity).isEqualTo(openSeverities.getOrDefault(severity.name(), 0L));
        }
        // Always returned, even with nothing open.
        assertThat(counts(summaryBody(allReader, "organizationIds", fixture.organization("Nothing Open").getId()),
                "openSeverities")).isEmpty();
    }

    // ── planned remediation ─────────────────────────────────────────────────────

    /** Saves an open HIGH finding in assessment A and dates it {@code days} from the database's today. */
    private String plannedFinding(String assessmentId, String name, String status, int days) {
        String id = fixture.save(fixture.finding(assessmentId, name, VulnerabilitySeverity.HIGH, status,
                LocalDateTime.now().minusDays(5)));
        jdbcTemplate.update("UPDATE vulnerabilities SET planned_remediation_date = CURRENT_DATE + ? WHERE id = ?",
                days, id);
        return id;
    }

    private long[] planned(String body) {
        return new long[] {number(body, "plannedTotal"), number(body, "plannedWithin"),
                number(body, "plannedOutside")};
    }

    private String plannedOrg() {
        return fixture.organization("Planned Org").getId();
    }

    @Test
    void plannedRemediationCounts() throws Exception {
        String org = plannedOrg();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Planned");
        plannedFinding(assessment, "planned-tomorrow", "Open", 1);
        plannedFinding(assessment, "planned-today", "Open", 0);
        plannedFinding(assessment, "planned-yesterday", "Open", -1);

        assertThat(planned(summaryBody(allReader, "organizationIds", org))).containsExactly(3, 2, 1);
    }

    @Test
    void plannedCountsLeaveOutClosedExceptedAndUntracked() throws Exception {
        String org = plannedOrg();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Planned");
        plannedFinding(assessment, "planned-tomorrow", "Open", 1);
        plannedFinding(assessment, "planned-yesterday", "Open", -1);
        plannedFinding(assessment, "planned-closed", "Closed", 1);
        plannedFinding(assessment, "planned-excepted", "Exception", 1);
        String untracked = fixture.save(fixture.finding(assessment, "planned-untracked",
                VulnerabilitySeverity.INFORMATIONAL, "Open", LocalDateTime.now().minusDays(5)));
        jdbcTemplate.update("UPDATE vulnerabilities SET planned_remediation_date = CURRENT_DATE + 1 WHERE id = ?",
                untracked);

        assertThat(planned(summaryBody(allReader, "organizationIds", org))).containsExactly(2, 1, 1);
    }

    @Test
    void plannedCountsEqualListTotals() throws Exception {
        String org = plannedOrg();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Planned");
        plannedFinding(assessment, "planned-tomorrow", "Open", 1);
        plannedFinding(assessment, "planned-today", "Open", 0);
        plannedFinding(assessment, "planned-yesterday", "Open", -1);
        plannedFinding(assessment, "planned-closed", "Closed", 1);
        plannedFinding(assessment, "planned-excepted", "Exception", -1);

        long[] tiles = planned(summaryBody(allReader, "organizationIds", org));

        assertThat(tiles).containsExactly(3, 2, 1);
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "remediationPlan", "ANY"))
                .isEqualTo(tiles[0]);
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "remediationPlan", "PLANNED"))
                .isEqualTo(tiles[1]);
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "remediationPlan", "PAST"))
                .isEqualTo(tiles[2]);
    }

    @Test
    void emptyScopeReturnsZeroPlannedCounts() throws Exception {
        String orgUser = externalUser(fixture.organization("Empty Planned Org").getId(),
                Permission.VULNERABILITIES_READ_ORG);

        assertThat(planned(summaryBody(orgUser))).containsExactly(0, 0, 0);
    }

    // ── exceptions override SLA tracking: off ───────────────────────────────────

    @Test
    void exceptedFindingsCountAsOpen_whenExceptionsDoNotOverrideSla() throws Exception {
        String org = fixture.organization("Tracked Exceptions Org").getId();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Tracked exceptions");
        fixture.save(fixture.finding(assessment, "open-within", VulnerabilitySeverity.HIGH, "Open",
                LocalDateTime.now().minusDays(5)));
        fixture.save(fixture.finding(assessment, "closed", VulnerabilitySeverity.HIGH, "Closed",
                LocalDateTime.now().minusDays(5)));
        // HIGH is due 60 days after opening: this one is past its SLA date, its exception runs on.
        Vulnerability excepted = fixture.finding(assessment, "excepted-past-sla", VulnerabilitySeverity.HIGH,
                "Exception", LocalDateTime.now().minusDays(90));
        excepted.setExceptionExpiryDate(LocalDateTime.now().plusDays(100));
        String exceptedId = fixture.save(excepted);
        jdbcTemplate.update("UPDATE vulnerabilities SET planned_remediation_date = CURRENT_DATE + 1 WHERE id = ?",
                exceptedId);

        String overriddenBody = summaryBody(allReader, "organizationIds", org);
        Expected overridden = read(overriddenBody);
        assertThat(List.of(overridden.total(), overridden.open(), overridden.closed(), overridden.exceptions(),
                overridden.withinSla(), overridden.outsideSla()))
                .containsExactly(3L, 1L, 1L, 1L, 1L, 0L);
        assertThat(planned(overriddenBody)).containsExactly(0, 0, 0);

        exceptionsOverrideSla(false);

        String trackedBody = summaryBody(allReader, "organizationIds", org);
        Expected tracked = read(trackedBody);
        assertThat(List.of(tracked.total(), tracked.open(), tracked.closed(), tracked.exceptions(),
                tracked.withinSla(), tracked.outsideSla()))
                .containsExactly(3L, 2L, 1L, 1L, 1L, 1L);
        assertThat(tracked.total()).isEqualTo(tracked.open() + tracked.closed());
        assertThat(tracked.exceptionActive()).isEqualTo(1);
        assertThat(planned(trackedBody)).containsExactly(1, 1, 0);
        assertEveryTileEqualsItsList(org, tracked);
        assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "remediationPlan", "ANY")).isEqualTo(1);

        exceptionsOverrideSla(true);

        assertThat(read(summaryBody(allReader, "organizationIds", org))).isEqualTo(overridden);
        assertThat(planned(summaryBody(allReader, "organizationIds", org))).containsExactly(0, 0, 0);
    }

    @Test
    void openSeveritiesIncludeExceptedFindings_whenExceptionsDoNotOverrideSla() throws Exception {
        String org = fixture.organization("Open Severities Tracked Org").getId();
        String assessment = fixture.assessment(org, null, org1.workflowAId(), "Open severities tracked");
        LocalDateTime opened = LocalDateTime.now().minusDays(5);
        fixture.save(fixture.finding(assessment, "high-open", VulnerabilitySeverity.HIGH, "Open", opened));
        Vulnerability excepted = fixture.finding(assessment, "high-excepted", VulnerabilitySeverity.HIGH,
                "Exception", opened);
        excepted.setExceptionExpiryDate(LocalDateTime.now().plusDays(100));
        fixture.save(excepted);

        assertThat(counts(summaryBody(allReader, "organizationIds", org), "openSeverities"))
                .containsExactly(Map.entry("HIGH", 1L));

        exceptionsOverrideSla(false);

        Map<String, Long> openSeverities = counts(summaryBody(allReader, "organizationIds", org), "openSeverities");
        assertThat(openSeverities).containsExactly(Map.entry("HIGH", 2L));
        for (VulnerabilitySeverity severity : VulnerabilitySeverity.values()) {
            assertThat(listTotal(org, "tracked", "true", "statusGroup", "OPEN", "severities", severity.name()))
                    .as("open %s", severity).isEqualTo(openSeverities.getOrDefault(severity.name(), 0L));
        }

        exceptionsOverrideSla(true);

        assertThat(counts(summaryBody(allReader, "organizationIds", org), "openSeverities"))
                .containsExactly(Map.entry("HIGH", 1L));
    }

    // ── refused ─────────────────────────────────────────────────────────────────

    @Test
    void teamReader_isForbidden() throws Exception {
        String teamReader = token("team-reader-" + UUID.randomUUID(), Permission.VULNERABILITIES_READ_TEAM);

        mockMvc.perform(get(SUMMARY).header("Authorization", "Bearer " + teamReader))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticated_isRefused() throws Exception {
        // The API configures no authentication entry point, so Spring Security refuses a request
        // without a token with 403 on every endpoint (as NotificationPreferenceControllerTest and
        // others pin), not 401.
        mockMvc.perform(get(SUMMARY)).andExpect(status().isForbidden());
    }

    // ── helpers ─────────────────────────────────────────────────────────────────

    /** The DTO's fields, read back from JSON; maps keep the response's key order. */
    private record Expected(long total, long open, long closed, long exceptions,
                            long withinSla, long outsideSla,
                            long exceptionActive, long exceptionExpiring, long exceptionExpired,
                            Map<String, Long> severities,
                            long notCounted, Map<String, Long> notCountedBySeverity) {}

    private static Map<String, Long> ordered(Object... keysAndValues) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], ((Number) keysAndValues[i + 1]).longValue());
        }
        return map;
    }

    private Expected summary(String token, String... params) throws Exception {
        return read(summaryBody(token, params));
    }

    private String summaryBody(String token, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(SUMMARY).header("Authorization", "Bearer " + token);
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static Expected read(String body) {
        return new Expected(
                number(body, "total"), number(body, "open"), number(body, "closed"), number(body, "exceptions"),
                number(body, "withinSla"), number(body, "outsideSla"),
                number(body, "exceptionActive"), number(body, "exceptionExpiring"), number(body, "exceptionExpired"),
                counts(body, "severities"),
                number(body, "notCounted"), counts(body, "notCountedBySeverity"));
    }

    private static long number(String body, String field) {
        Number n = JsonPath.read(body, "$.data." + field);
        return n.longValue();
    }

    private static Map<String, Long> counts(String body, String field) {
        Map<String, Number> raw = JsonPath.read(body, "$.data." + field);
        Map<String, Long> map = new LinkedHashMap<>();
        raw.forEach((k, v) -> map.put(k, v.longValue()));
        return map;
    }

    /**
     * {@code pagination.totalElements} of the vulnerability list in {@code organizationId} (null = no
     * organization filter) with the given params.
     */
    private long listTotal(String organizationId, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/v1/vulnerabilities")
                .header("Authorization", "Bearer " + allReader);
        if (organizationId != null) {
            request.param("organizationIds", organizationId);
        }
        for (int i = 0; i + 1 < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Number total = JsonPath.read(body, "$.pagination.totalElements");
        return total.longValue();
    }

    private String token(String username, Permission permission) {
        return jwtService.generateToken(username, List.of(new SimpleGrantedAuthority(permission.getPermission())));
    }

    private String externalUser(String organizationId, Permission permission) {
        return token(externalUserEntity(organizationId).getUsername(), permission);
    }

    private User externalUserEntity(String organizationId) {
        String username = "client-" + UUID.randomUUID();
        return userRepository.save(User.builder()
                .username(username)
                .firstName("C").lastName("U")
                .email(username + "@client.test")
                .password("x")
                .loginOption(LoginOption.NATIVE)
                .organizationId(organizationId)
                .isInternal(false)
                .failedLoginAttempts(0)
                .createdAt(LocalDateTime.now())
                .build());
    }
}
