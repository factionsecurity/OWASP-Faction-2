package com.faction.clientportal.service.lifecycle;

/**
 * Extension point that can mark an application read-only. Core ships no implementation: when no
 * bean is present no application is ever locked.
 */
public interface ApplicationLockCheck {

    boolean isLocked(String applicationId);
}
