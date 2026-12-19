package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationStatus;
import org.springframework.security.core.Authentication;

import java.util.Set;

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

    /**
     * False: the CSV format's retire rule does not apply to this existing application, so a row that
     * would retire it is a plain update; its fields still update. Also the default of
     * {@link #csvMayRestore}. Default: it applies.
     */
    default boolean csvRulesApply(Application application) {
        return true;
    }

    /**
     * False: the CSV format's restore rule does not apply to this existing application, so a row that
     * would restore it is a plain update; its fields still update. Default: {@link #csvRulesApply}.
     */
    default boolean csvMayRestore(Application application) {
        return csvRulesApply(application);
    }

    /**
     * Whether a CSV row may update this existing application although it is read-only (see
     * {@code ApplicationLockCheck}). True: the row is applied instead of skipped, and
     * {@link #csvBeforeSave} runs before its save so the hook can let that one write through; the
     * application stays read-only to everything else. Default: no, such rows are skipped.
     */
    default boolean csvUpdatesLocked(Application application) {
        return false;
    }

    /**
     * Just before a CSV row saves an existing application, inside the row's transaction: after the
     * row's values and any {@code status}-column change are applied, and before the format's retire
     * or restore rule runs ({@link #csvDecommission} / {@link #csvRestore}). Default: do nothing.
     */
    default void csvBeforeSave(Application application, Authentication authentication) {}

    /**
     * After every row is matched: which existing applications no row matched should be retired, or
     * a refusal that stops the sync before anything is written. Called in the preview and again in
     * the import with identical inputs. Default: nothing to retire, no refusal.
     *
     * @param formatName            the detected format's name, or {@code null} for the standard template
     * @param matchedApplicationIds every existing application some row matched, including rows left alone
     * @param namesToCreate         names of the rows that will create an application
     * @param rowErrors             whether the plan has any row error
     * @param acknowledgeRetired    the uploader's acknowledgement, passed through from the request
     */
    default UnmatchedApplications csvUnmatched(String formatName, Set<String> matchedApplicationIds,
                                               Set<String> namesToCreate, boolean rowErrors,
                                               boolean acknowledgeRetired, Authentication authentication) {
        return UnmatchedApplications.NONE;
    }

    /**
     * On a confirmed import, retire one application named by {@link #csvUnmatched}. Called after all
     * rows, in its own transaction; a status set on {@code application} here is saved. Default: do nothing.
     */
    default void csvDecommissionUnmatched(Application application, Authentication authentication) {}

    /**
     * After a row was applied (created or updated), inside the row's transaction and after its save.
     * {@code formatName} is {@code null} for the standard template. Default: do nothing.
     */
    default void csvApplied(Application application, String formatName) {}
}
