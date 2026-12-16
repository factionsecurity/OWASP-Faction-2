package com.faction.clientportal.service.lifecycle;

/**
 * Extension point that can mark an application read-only. Core ships no implementation: when no
 * bean is present no application is ever locked.
 */
public interface ApplicationLockCheck {

    boolean isLocked(String applicationId);

    /**
     * Whether any application may be locked right now. Lets callers that check many records (jobs,
     * pollers) skip the lookups entirely when nothing is. Must never answer false while something
     * is locked; the default is the safe answer.
     */
    default boolean anyLocked() {
        return true;
    }
}
