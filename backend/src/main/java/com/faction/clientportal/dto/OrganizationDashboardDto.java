package com.faction.clientportal.dto;

import java.util.Map;

/**
 * The organizational dashboard's tiles. Every top-level count is over <em>tracked</em> findings only
 * (the finding's severity has an SLA in its own assessment's workflow); untracked findings are reported
 * apart as {@code notCounted}. Each count equals the total of the vulnerability list filtered to it
 * (see {@code GET /api/v1/vulnerabilities} with {@code tracked}, {@code statusGroup}, {@code slaState},
 * {@code exceptionState}).
 *
 * <p>{@code open + closed + exceptions = total}; {@code withinSla + outsideSla = open};
 * {@code exceptionActive + exceptionExpired = exceptions}; {@code exceptionExpiring} is part of
 * {@code exceptionActive}.
 *
 * <p>{@code plannedTotal} counts tracked open findings with a planned remediation date;
 * {@code plannedWithin + plannedOutside = plannedTotal}, outside meaning the date is before today.
 *
 * @param severities           tracked findings per severity name, CRITICAL first, only severities
 *                             with at least one
 * @param openSeverities       open tracked findings per severity name, same order and rule as
 *                             {@code severities}; always present (exceptions follow the dashboard setting)
 * @param notCountedBySeverity untracked findings per severity name, same order and rule, then
 *                             findings with no severity under {@link #NO_SEVERITY}; its values sum
 *                             to {@code notCounted}
 */
public record OrganizationDashboardDto(
        long total, long open, long closed, long exceptions,
        long withinSla, long outsideSla,
        long exceptionActive, long exceptionExpiring, long exceptionExpired,
        long plannedTotal, long plannedWithin, long plannedOutside,
        Map<String, Long> severities,
        long notCounted,
        Map<String, Long> notCountedBySeverity,
        Map<String, Long> openSeverities) {

    /** The {@code notCountedBySeverity} key of findings with no severity, after INFORMATIONAL. */
    public static final String NO_SEVERITY = "NONE";

    public static OrganizationDashboardDto empty() {
        return new OrganizationDashboardDto(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of(), 0, Map.of(), Map.of());
    }
}
