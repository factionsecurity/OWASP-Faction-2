package com.faction.clientportal.service.lifecycle;

import java.util.Set;

/**
 * The ids an application purge removes, collected before anything is deleted. Every set includes
 * soft-deleted rows. Notebook node ids cover the application's whole notebook tree plus the root
 * nodes owned by its assessments.
 */
public record PurgeScope(String applicationId, Set<String> assessmentIds, Set<String> vulnerabilityIds,
                         Set<String> retestIds, Set<String> notebookNodeIds) {

    public PurgeScope {
        assessmentIds = Set.copyOf(assessmentIds);
        vulnerabilityIds = Set.copyOf(vulnerabilityIds);
        retestIds = Set.copyOf(retestIds);
        notebookNodeIds = Set.copyOf(notebookNodeIds);
    }
}
