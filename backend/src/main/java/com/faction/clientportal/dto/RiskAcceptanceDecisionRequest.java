package com.faction.clientportal.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * Approve a pending request (every field an optional override of the proposal) or accept the risk
 * directly (justification and exactly one of {@code expiryDate} / {@code noExpiry} required).
 */
@Data
public class RiskAcceptanceDecisionRequest {

    private String justification;

    private LocalDateTime expiryDate;

    private Boolean noExpiry;
}
