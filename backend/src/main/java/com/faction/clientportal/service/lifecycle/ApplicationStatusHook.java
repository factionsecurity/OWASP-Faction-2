package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import org.springframework.security.core.Authentication;

/**
 * Extension point around application status writes. Core ships no implementation: when no bean
 * is present a status is a plain label.
 */
public interface ApplicationStatusHook {

    /** Where a status change came from. */
    enum StatusChangeSource { EDIT, CSV_SYNC }

    /**
     * Called before a status write, inside the save's transaction, only when {@code from != to}.
     * {@code from} is {@code null} when an application is created, and either {@code from} or
     * {@code to} may be {@code null} when a status is unset or cleared. Throw to veto
     * (for example an {@code AccessDeniedException}); nothing is saved when this throws.
     */
    void beforeStatusChange(Application application, ApplicationStatus from, ApplicationStatus to,
                            Authentication authentication, StatusChangeSource source);

    /**
     * A CSV row says this existing application is retired. Called inside the row's transaction,
     * after the row's values are applied to {@code application} and before it is saved; a status
     * set on {@code application} here is saved with it. Default: do nothing.
     */
    default void csvDecommission(Application application, Authentication authentication) {}

    /** A CSV row says this existing application is active again. Called like {@link #csvDecommission}. Default: do nothing. */
    default void csvRestore(Application application, Authentication authentication) {}

    /**
     * Whether a CSV row moving an application from {@code from} to {@code to} (either may be
     * {@code null}) must be confirmed by the uploader first. {@code from == null} means the row creates
     * the application; {@code to == null} means "restore to the previous status". When true the change appears in the
     * import preview and the import needs that preview's fingerprint. Default: never.
     */
    default boolean requiresConfirmation(ApplicationStatus from, ApplicationStatus to) {
        return false;
    }
}
