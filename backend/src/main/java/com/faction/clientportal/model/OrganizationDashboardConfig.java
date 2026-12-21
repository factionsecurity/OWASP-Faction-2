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

    /**
     * An exception takes the finding out of the open and SLA counts and extends its due date to the
     * exception's expiry. Off: an exception does not change tracking, so the finding still counts as
     * open and as within or outside its SLA.
     */
    @Builder.Default
    @Column(name = "exceptions_override_sla", nullable = false)
    private boolean exceptionsOverrideSla = true;

    private LocalDateTime updatedAt;

    private String updatedBy;
}
