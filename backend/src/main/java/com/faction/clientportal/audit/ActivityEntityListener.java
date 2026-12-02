package com.faction.clientportal.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Fills in the current request's {@link ActivityContext} from the records it writes: names the
 * record, says where it sits and, on an update, what changed — for every entity with an
 * {@link ActivityRecordDescriptor}, without the services that write them taking part.
 *
 * <p>Runs inside the action's flush, so it does as little as it can there: reads the entity's own
 * state, compares the before and after arrays, and hands the context suppliers that resolve names
 * and context lines later, when the row is written. It never queries, never touches a lazy
 * association, and never throws — a failure is logged at ERROR and the action carries on. Outside
 * a logged request (scheduled jobs, startup, tests calling services) it returns at once.
 *
 * <h2>Which record a row is about</h2>
 * The whole rule, split between {@link #apply} here and {@link ActivityContext#record}, in the order
 * it is applied to each insert, update or delete of a described entity while a context is current
 * (the "declared type" is the handler's {@link LogActivity#type()}, or a standalone action's seed type):
 * <ol>
 *   <li><b>Eligible.</b> A record of the declared type is always eligible. A record of any other type
 *       is eligible only if all three hold: the write is significant (a delete always is; an update
 *       when a described field changed; an insert unless its descriptor compares inserts with
 *       defaults and nothing differs), its descriptor is not {@code onlyWhenDeclared} (a setting kept
 *       by its own screens), and the handler's path did not name a record ({@code hasIdFromPath}).
 *       So a side effect — a sign-in stamp, a deleted team's members, the next application ID —
 *       never becomes the row's subject. An ineligible record is ignored entirely.</li>
 *   <li><b>First wins.</b> Once a bulk {@linkplain ActivityContext#count(int) count} is set, no
 *       record is named. Otherwise the first eligible record becomes the primary one; the same
 *       record again only refreshes its name.</li>
 *   <li><b>Declared type takes over.</b> A later eligible record replaces the primary only when
 *       the primary is <em>not</em> of the declared type and the newcomer <em>is</em>; the old
 *       primary's changes and context are dropped. Any other later record is ignored.</li>
 *   <li><b>Only the primary's detail.</b> Changes and the context line are taken only from the
 *       record that is primary when it is written.</li>
 *   <li><b>Nothing named.</b> If no record was named, the row is about the declared type and the
 *       id from the path, and {@link ActivityRecordLookup#nameFromId} looks the name up when the
 *       row is written.</li>
 * </ol>
 * A handler or service may also call {@link ActivityContext#record} directly; that call goes
 * through steps 2–3 the same way.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ActivityEntityListener implements PostInsertEventListener, PostUpdateEventListener,
        PostDeleteEventListener {

    private final ActivityDescriptorRegistry registry;

    @Override
    public void onPostInsert(PostInsertEvent event) {
        try {
            ActivityRecordDescriptor<Object> descriptor = descriptorFor(event.getEntity());
            if (descriptor == null) return;
            Optional<ActivityContext> context = ActivityContext.current();
            if (context.isEmpty()) return;
            List<Supplier<FieldChange>> changes = List.of();
            if (descriptor.comparesInsertsWithDefaults()) {
                EntityPersister persister = event.getPersister();
                changes = descriptor.diff(persister.getPropertyNames(),
                        persister.getValues(descriptor.defaults()), event.getState());
            }
            apply(context.get(), descriptor, event.getEntity(), event.getId(), changes,
                    !descriptor.comparesInsertsWithDefaults() || !changes.isEmpty());
        } catch (Exception e) {
            log.error("Could not describe a new record for the activity log", e);
        }
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        try {
            ActivityRecordDescriptor<Object> descriptor = descriptorFor(event.getEntity());
            if (descriptor == null) return;
            Optional<ActivityContext> context = ActivityContext.current();
            if (context.isEmpty()) return;
            List<Supplier<FieldChange>> changes = event.getOldState() == null ? List.of()
                    : descriptor.diff(event.getPersister().getPropertyNames(), event.getOldState(), event.getState());
            apply(context.get(), descriptor, event.getEntity(), event.getId(), changes, !changes.isEmpty());
        } catch (Exception e) {
            log.error("Could not describe a changed record for the activity log", e);
        }
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        try {
            ActivityRecordDescriptor<Object> descriptor = descriptorFor(event.getEntity());
            if (descriptor == null) return;
            Optional<ActivityContext> context = ActivityContext.current();
            if (context.isEmpty()) return;
            apply(context.get(), descriptor, event.getEntity(), event.getId(), List.of(), true);
        } catch (Exception e) {
            log.error("Could not describe a deleted record for the activity log", e);
        }
    }

    /**
     * Names the record and, when it is the primary one, adds its changes and context.
     *
     * @param significant whether the write changed something a person would recognise; one that
     *                    did not names the record only when it is of the handler's declared type
     */
    private static void apply(ActivityContext context, ActivityRecordDescriptor<Object> descriptor, Object entity,
                              Object id, List<Supplier<FieldChange>> changes, boolean significant) {
        String type = descriptor.recordType();
        boolean declared = type.equals(context.declaredType());
        // A handler whose path names its record has said what the row is about: another type
        // written alongside (a team's members, an application's assessments) is a side effect.
        if (!declared && (!significant || descriptor.onlyWhenDeclared() || context.hasIdFromPath())) return;
        String recordId = id == null ? null : String.valueOf(id);
        context.record(type, recordId, descriptor.namesLater() ? null : descriptor.nameOf(entity));
        if (!context.isPrimary(type, recordId)) return;
        context.changesLater(changes);
        descriptor.describeLater(context, entity);
    }

    @SuppressWarnings("unchecked")
    private ActivityRecordDescriptor<Object> descriptorFor(Object entity) {
        return entity == null ? null : registry.find((Class<Object>) entity.getClass());
    }

    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }
}
