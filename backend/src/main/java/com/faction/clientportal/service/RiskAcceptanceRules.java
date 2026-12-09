package com.faction.clientportal.service;

import com.faction.clientportal.model.Vulnerability;

/** Shared rules for the app-owner risk-acceptance flow. Static helpers only. */
public final class RiskAcceptanceRules {

    private RiskAcceptanceRules() {
    }

    /**
     * A risk acceptance is pending when an app owner requested it, it is still awaiting a decision,
     * and the finding has not already moved to Exception. A hand-set "Requested" approval has no
     * requester, so it is not pending.
     */
    public static boolean riskAcceptancePending(Vulnerability v) {
        return v.getExceptionRequestedBy() != null
                && "Requested".equals(v.getExceptionApproval())
                && !"Exception".equals(v.getStatus());
    }
}
