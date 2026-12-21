package com.faction.clientportal.service.lifecycle;

import java.util.Set;

/**
 * Extension point for modules that keep their own rows about an application, its assessments,
 * findings, retests or notebook nodes. {@link ApplicationPurgeService} calls every participant
 * bean inside the purge transaction, before the application row itself is deleted.
 */
public interface ApplicationPurgeParticipant {

    /** Delete this module's rows for the given ids. Called inside the purge transaction. */
    void purge(PurgeScope scope);

    /** Entity classes this participant handles, for the completeness test. */
    Set<Class<?>> handles();
}
