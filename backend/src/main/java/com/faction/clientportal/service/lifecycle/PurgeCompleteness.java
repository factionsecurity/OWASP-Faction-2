package com.faction.clientportal.service.lifecycle;

import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.Metamodel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Finds JPA entities that hold an application, assessment, finding, retest or notebook id but that
 * no purge code accounts for. Lives in main code so every build (core alone, or with an overlay's
 * entities and participants) can run the same check against the entities in its own context.
 */
public final class PurgeCompleteness {

    /** Field names that point at something an application purge removes. */
    public static final Set<String> ID_FIELDS = Set.of(
            "applicationId", "assessmentId", "vulnerabilityId", "retestId",
            "nodeId", "notebookNodeId", "sourceApplicationId", "targetApplicationId",
            "applicationSurveyId", "targetId", "recordId");

    private PurgeCompleteness() {}

    /**
     * @param metamodel the running persistence unit's metamodel
     * @param handled   entity classes the purge (core and participants) deletes
     * @param excluded  entity classes deliberately left alone, with the reason
     * @return one line per offending entity, naming the matching fields; empty when complete
     */
    public static List<String> unhandled(Metamodel metamodel, Set<Class<?>> handled,
                                         Map<Class<?>, String> excluded) {
        List<String> offenders = new ArrayList<>();
        List<EntityType<?>> entities = new ArrayList<>(metamodel.getEntities());
        entities.sort(Comparator.comparing(e -> e.getJavaType().getName()));
        for (EntityType<?> entity : entities) {
            Class<?> type = entity.getJavaType();
            if (handled.contains(type) || excluded.containsKey(type)) continue;
            Set<String> matches = new TreeSet<>();
            for (Attribute<?, ?> attribute : entity.getAttributes()) {
                if (ID_FIELDS.contains(attribute.getName())) matches.add(attribute.getName());
            }
            if (!matches.isEmpty()) {
                offenders.add(type.getName() + " " + matches);
            }
        }
        return offenders;
    }
}
