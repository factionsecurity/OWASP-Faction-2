package com.faction.clientportal.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.time.LocalDateTime;

/** An app owner's request to accept the risk of a finding. Exactly one of {@code expiryDate} / {@code noExpiry}. */
@Data
public class RiskAcceptanceRequest {

    /** Business justification, rich text HTML. */
    @NotBlank
    private String justification;

    private LocalDateTime expiryDate;

    private Boolean noExpiry;
}
