package com.faction.clientportal.dto;

/** Organizational Dashboard settings. */
public record OrganizationDashboardConfigDto(
        boolean showExceptions,
        boolean showPlannedRemediation,
        boolean exceptionsTrackedAsOpen) {
}
