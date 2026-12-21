package com.faction.clientportal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * The single row ({@code id = "default"}) that configures the Organizational Dashboard: which
 * optional sections it shows, and whether an exception changes how a finding is tracked.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "organization_dashboard_config")
public class OrganizationDashboardConfig {

    public static final String DEFAULT_ID = "default";

    @Id
    private String id;

    /** Shows the Exceptions section and the Exceptions tile. */
    @Builder.Default
    @Column(name = "show_exceptions", nullable = false)
    private boolean showExceptions = true;

    /** Shows how open findings are doing against their planned remediation date. */
    @Builder.Default
    @Column(name = "show_planned_remediation", nullable = false)
    private boolean showPlannedRemediation = false;

    /** An exception does not change tracking: the finding still counts as open and as within or outside its SLA. */
    @Builder.Default
    @Column(name = "exceptions_tracked_as_open", nullable = false)
    private boolean exceptionsTrackedAsOpen = false;

    private LocalDateTime updatedAt;

    private String updatedBy;
}
