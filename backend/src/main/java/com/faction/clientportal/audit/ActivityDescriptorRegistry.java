package com.faction.clientportal.audit;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every {@link ActivityRecordDescriptor} bean — core's and any the paid edition declares — by the
 * entity class it describes. Two descriptors for one entity is a configuration mistake and fails
 * startup rather than letting one silently win.
 */
@Component
public class ActivityDescriptorRegistry {

    private final Map<Class<?>, ActivityRecordDescriptor<?>> byEntity = new LinkedHashMap<>();

    public ActivityDescriptorRegistry(List<ActivityRecordDescriptor<?>> descriptors) {
        for (ActivityRecordDescriptor<?> descriptor : descriptors) {
            if (byEntity.putIfAbsent(descriptor.entityType(), descriptor) != null) {
                throw new IllegalStateException("Two activity descriptors for " + descriptor.entityType().getName());
            }
        }
    }

    /** The descriptor for this entity class, or null when its writes carry no detail. */
    @SuppressWarnings("unchecked")
    public <T> ActivityRecordDescriptor<T> find(Class<T> entityType) {
        return (ActivityRecordDescriptor<T>) byEntity.get(entityType);
    }

    public Collection<ActivityRecordDescriptor<?>> all() {
        return Collections.unmodifiableCollection(byEntity.values());
    }
}
