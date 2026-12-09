package com.faction.clientportal.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** Rejects a pending risk acceptance request. */
@Data
public class RiskAcceptanceRejectRequest {

    @NotBlank
    private String reason;
}
