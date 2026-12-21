package com.faction.clientportal.dto;

import jakarta.validation.constraints.NotNull;

/**
 * The body of a settings save. Every field is required: a missing boolean would otherwise read as
 * false, and a missing {@code exceptionsOverrideSla} would silently change how exceptions are tracked.
 */
public record UpdateOrganizationDashboardConfigRequest(
        @NotNull Boolean showExceptions,
        @NotNull Boolean showPlannedRemediation,
        @NotNull Boolean exceptionsOverrideSla) {

    public OrganizationDashboardConfigDto toDto() {
        return new OrganizationDashboardConfigDto(showExceptions, showPlannedRemediation, exceptionsOverrideSla);
    }
}
