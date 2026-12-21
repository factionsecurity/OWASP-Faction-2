package com.faction.clientportal.service;

import com.faction.clientportal.dto.OrganizationDashboardDto;
import com.faction.clientportal.model.VulnerabilitySeverity;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.repository.VulnerabilityRepositoryCustom.DashboardRow;
import com.faction.clientportal.repository.VulnerabilitySearchCriteria;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The organizational dashboard's counts, scoped to what the caller may read exactly as
 * {@link GlobalVulnerabilityService#summary} scopes the vulnerability summary — the controller's
 * {@code @RequiresPermission} only gates, this applies the row-level scope. Filters narrow within the
 * scope, never widen it.
 */
@Service
@RequiredArgsConstructor
public class OrganizationDashboardService {

    private final VulnerabilityRepository vulnerabilityRepository;
    private final VulnerabilityScopeResolver scopeResolver;

    /** The dashboard's narrowing filters; every one is optional and only narrows within the caller's scope. */
    public record Filters(List<String> organizationIds, String subOrganizationId,
                          List<String> assessmentTypeIds, List<String> applicationIds,
                          LocalDateTime openedFrom, LocalDateTime openedTo) {}

    public OrganizationDashboardDto summary(Filters filters, Authentication authentication) {
        var es = scopeResolver.effectiveScope(filters.organizationIds(), (String) null, authentication);
        if (es.denied()) {
            return OrganizationDashboardDto.empty();
        }
        // subOrganizationId is ANDed with the resolved scope, so an out-of-scope sub-organization
        // yields zeros rather than widening the slice.
        var criteria = VulnerabilitySearchCriteria.builder()
                .organizationIds(es.orgIds())
                .scopeAppIds(es.scopeAppIds())
                .subOrganizationId(filters.subOrganizationId() == null || filters.subOrganizationId().isBlank() ? null : filters.subOrganizationId())
                .applicationIds(es.appIds())
                .teamIds(es.teamIds())
                .assessorId(es.assessorId())
                .assessmentTypeIds(filters.assessmentTypeIds())
                .filterApplicationIds(filters.applicationIds())
                .openedFrom(filters.openedFrom())
                .openedTo(filters.openedTo())
                // The rows count closed findings themselves; the list's "hide closed" must not apply.
                .includeClosed(true)
                .build();
        return toDto(vulnerabilityRepository.dashboardCounts(criteria));
    }

    /**
     * The assessment type ids that have at least one finding the dashboard would count in the
     * organization / sub-organization slice, within the caller's scope. Assessment type, application
     * and date filters do not apply: this only says which types have data. Empty when the scope is denied.
     */
    public List<String> assessmentTypeIds(List<String> organizationIds, String subOrganizationId,
                                          Authentication authentication) {
        var es = scopeResolver.effectiveScope(organizationIds, (String) null, authentication);
        if (es.denied()) {
            return List.of();
        }
        var criteria = VulnerabilitySearchCriteria.builder()
                .organizationIds(es.orgIds())
                .scopeAppIds(es.scopeAppIds())
                .subOrganizationId(subOrganizationId == null || subOrganizationId.isBlank() ? null : subOrganizationId)
                .applicationIds(es.appIds())
                .teamIds(es.teamIds())
                .assessorId(es.assessorId())
                .includeClosed(true)
                .build();
        return vulnerabilityRepository.dashboardAssessmentTypeIds(criteria);
    }

    private static OrganizationDashboardDto toDto(List<DashboardRow> rows) {
        long total = 0, open = 0, closed = 0, exceptions = 0, withinSla = 0, outsideSla = 0;
        long exceptionActive = 0, exceptionExpiring = 0, exceptionExpired = 0, notCounted = 0;
        long plannedTotal = 0, plannedWithin = 0, plannedOutside = 0;
        long untrackedWithoutSeverity = 0;
        VulnerabilitySeverity[] severities = VulnerabilitySeverity.values();
        long[] trackedBySeverity = new long[severities.length];
        long[] openBySeverity = new long[severities.length];
        long[] untrackedBySeverity = new long[severities.length];

        for (DashboardRow row : rows) {
            boolean named = row.severity() >= 0 && row.severity() < severities.length;
            if (!row.tracked()) {
                notCounted += row.total();
                if (named) untrackedBySeverity[row.severity()] += row.total();
                else untrackedWithoutSeverity += row.total();
                continue;
            }
            total += row.total();
            open += row.open();
            closed += row.closed();
            exceptions += row.exceptions();
            withinSla += row.withinSla();
            outsideSla += row.outsideSla();
            exceptionActive += row.exceptionActive();
            exceptionExpiring += row.exceptionExpiring();
            exceptionExpired += row.exceptionExpired();
            plannedTotal += row.plannedTotal();
            plannedWithin += row.plannedWithin();
            plannedOutside += row.plannedOutside();
            if (named) {
                trackedBySeverity[row.severity()] += row.total();
                openBySeverity[row.severity()] += row.open();
            }
        }
        Map<String, Long> notCountedBySeverity = bySeverity(untrackedBySeverity);
        if (untrackedWithoutSeverity > 0) {
            notCountedBySeverity.put(OrganizationDashboardDto.NO_SEVERITY, untrackedWithoutSeverity);
        }
        return new OrganizationDashboardDto(total, open, closed, exceptions, withinSla, outsideSla,
                exceptionActive, exceptionExpiring, exceptionExpired,
                plannedTotal, plannedWithin, plannedOutside,
                bySeverity(trackedBySeverity), notCounted, notCountedBySeverity, bySeverity(openBySeverity));
    }

    /** Severity name → count in severity order (CRITICAL first), leaving out severities with none. */
    private static Map<String, Long> bySeverity(long[] counts) {
        Map<String, Long> map = new LinkedHashMap<>();
        VulnerabilitySeverity[] severities = VulnerabilitySeverity.values();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] > 0) map.put(severities[i].name(), counts[i]);
        }
        return map;
    }
}
