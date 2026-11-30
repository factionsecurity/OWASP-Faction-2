package com.faction.clientportal.audit;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Names a row's record from its id when nothing written during the request named it — a comment
 * or a stage completion stored beside the vulnerability, a report generated for an assessment, the
 * assessment whose findings were reordered. Runs when the row is written, after the action.
 */
@Component
@RequiredArgsConstructor
class ActivityRecordLookup {

    private final ActivityDescriptorRegistry registry;
    private final EntityManager entityManager;

    void nameFromId(ActivityContext activity) {
        String id = activity.recordId();
        if (id == null || activity.count() != null || activity.recordName() != null) return;
        for (ActivityRecordDescriptor<?> descriptor : registry.all()) {
            if (descriptor.hasName() && descriptor.recordType().equals(activity.recordType())
                    && describe(activity, descriptor, id)) {
                return;
            }
        }
    }

    private <T> boolean describe(ActivityContext activity, ActivityRecordDescriptor<T> descriptor, String id) {
        T entity;
        try {
            entity = entityManager.find(descriptor.entityType(), id);
        } catch (IllegalArgumentException wrongIdType) {
            return false;
        }
        if (entity == null) return false;
        activity.record(descriptor.recordType(), id, descriptor.namesLater() ? null : descriptor.nameOf(entity));
        // A context line already set still wins: the late one is only read when there is none.
        descriptor.describeLater(activity, entity);
        return true;
    }
}
