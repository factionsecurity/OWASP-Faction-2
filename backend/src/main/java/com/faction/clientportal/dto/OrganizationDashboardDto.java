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
 * @param severities           tracked findings per severity name, CRITICAL first, only severities
 *                             with at least one
 * @param notCountedBySeverity untracked findings per severity name, same order and rule; a finding
 *                             with no severity is in {@code notCounted} but under no key here
 */
public record OrganizationDashboardDto(
        long total, long open, long closed, long exceptions,
        long withinSla, long outsideSla,
        long exceptionActive, long exceptionExpiring, long exceptionExpired,
        Map<String, Long> severities,
        long notCounted,
        Map<String, Long> notCountedBySeverity) {

    public static OrganizationDashboardDto empty() {
        return new OrganizationDashboardDto(0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of(), 0, Map.of());
    }
}
