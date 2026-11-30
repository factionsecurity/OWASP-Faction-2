package com.faction.clientportal.audit;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Names a row's record from its id when nothing written during the request named it — a comment
 * or a stage completion stored beside the vulnerability, a report generated for an assessment, the
 * assessment whose findings were reordered. Runs when the row is written, after the action.
 */
@Slf4j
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
        } catch (RuntimeException e) {
            log.error("Could not look up the {} an activity log entry is about", descriptor.recordType(), e);
            return false;
        }
        if (entity == null) return false;
        // A record that cannot be named loses its name, never the row.
        String name = null;
        if (!descriptor.namesLater()) {
            try {
                name = descriptor.nameOf(entity);
            } catch (RuntimeException e) {
                log.error("Could not name the {} an activity log entry is about", descriptor.recordType(), e);
            }
        }
        activity.record(descriptor.recordType(), id, name);
        // A context line already set still wins: the late one is only read when there is none.
        descriptor.describeLater(activity, entity);
        return true;
    }
}
