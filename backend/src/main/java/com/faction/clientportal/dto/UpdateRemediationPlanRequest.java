package com.faction.clientportal.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/** Sets, changes or clears a finding's planned remediation date and remediation plan. */
@Data
public class UpdateRemediationPlanRequest {

    private LocalDateTime plannedRemediationDate;

    /** When true, removes the planned date. Wins over {@code plannedRemediationDate}. */
    private Boolean clearPlannedRemediationDate;

    /** Plain text; null leaves it unchanged, blank clears it. */
    @Size(max = 10000, message = "Remediation plan must be at most 10000 characters")
    private String remediationPlan;
}
