package com.faction.clientportal.audit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * What the current change is about, filled in while the request runs and read once it has
 * succeeded. One per logged request, held in a request attribute; handlers and services add detail
 * through {@link #current()} and never need to know whether the request is being logged.
 *
 * <p>It starts from the handler's declared record type and verb and the record id from the path.
 * The first {@link #record} call names the primary record, except that a later call for the
 * declared type takes over from one of another type: a service that touches the parent assessment
 * before the vulnerability being closed does not steal the row.
 */
@Slf4j
public final class ActivityContext {

    /** The request attribute the context lives under. */
    static final String ATTRIBUTE = ActivityContext.class.getName();

    private final String declaredType;
    private final String idFromPath;
    private String verb;
    private String recordType;
    private String recordId;
    private String recordName;
    private String contextLine;
    private Supplier<String> contextLater;
    private final List<FieldChange> changes = new ArrayList<>();
    private final List<Supplier<FieldChange>> changesLater = new ArrayList<>();
    private boolean skipped;

    ActivityContext(String declaredType, String verb, String idFromPath) {
        this.declaredType = declaredType;
        this.verb = verb;
        this.idFromPath = idFromPath;
    }

    /** The context of the change the current request is making; empty outside a logged request. */
    public static Optional<ActivityContext> current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) return Optional.empty();
        return Optional.ofNullable(attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST))
                .filter(ActivityContext.class::isInstance)
                .map(ActivityContext.class::cast);
    }

    /** Names the record the change is about. See the class comment for which call wins. */
    public void record(String type, String id, String name) {
        if (recordType == null) {
            set(type, id, name);
        } else if (Objects.equals(recordType, type) && Objects.equals(recordId, id)) {
            if (name != null) recordName = name;
        } else if (!Objects.equals(recordType, declaredType) && Objects.equals(type, declaredType)) {
            set(type, id, name);
            changes.clear();
            changesLater.clear();
            contextLine = null;
            contextLater = null;
        }
    }

    /** True when {@code type}/{@code id} is the record this row is about. */
    boolean isPrimary(String type, String id) {
        return Objects.equals(recordType, type) && Objects.equals(recordId, id);
    }

    String declaredType() {
        return declaredType;
    }

    /** True when the handler's path named the record it acts on. */
    boolean hasIdFromPath() {
        return idFromPath != null;
    }

    private void set(String type, String id, String name) {
        recordType = type;
        recordId = id;
        recordName = name;
    }

    /** Where the record sits, e.g. {@code "Acme Web / Q4 Pentest"}. */
    public void context(String contextLine) {
        this.contextLine = contextLine;
    }

    /**
     * The context line, worked out only when the row is written — after the action, outside its
     * flush — so it may read other records. A line set with {@link #context(String)} wins.
     */
    void contextLater(Supplier<String> contextLine) {
        this.contextLater = contextLine;
    }

    /** Field changes on the primary record; dropped if another record later becomes the primary. */
    public void changes(List<FieldChange> changes) {
        if (changes != null) this.changes.addAll(changes);
    }

    /** As {@link #changes(List)}, each change worked out only when the row is written. */
    void changesLater(List<Supplier<FieldChange>> changes) {
        if (changes != null) this.changesLater.addAll(changes);
    }

    /**
     * This request changes nothing after all — a dry run or preview through a handler that otherwise
     * writes — so no row is written for it.
     */
    public void skip() {
        skipped = true;
    }

    boolean skipped() {
        return skipped;
    }

    public void verb(String verb) {
        if (verb != null && !verb.isBlank()) this.verb = verb;
    }

    public String verb() {
        return verb;
    }

    public String recordType() {
        return recordType != null ? recordType : declaredType;
    }

    /** The named record's id, or for the declared type with none named, the id from the path. */
    public String recordId() {
        if (recordType == null || (recordId == null && Objects.equals(recordType, declaredType))) {
            return recordId != null ? recordId : idFromPath;
        }
        return recordId;
    }

    public String recordName() {
        return recordName;
    }

    public String contextLine() {
        if (contextLine != null || contextLater == null) return contextLine;
        try {
            return contextLater.get();
        } catch (Exception e) {
            log.error("Could not work out the context of an activity log entry", e);
            return null;
        }
    }

    public List<FieldChange> changes() {
        List<FieldChange> all = new ArrayList<>(changes);
        for (Supplier<FieldChange> later : changesLater) {
            try {
                FieldChange change = later.get();
                if (change != null) all.add(change);
            } catch (Exception e) {
                log.error("Could not work out a change for an activity log entry", e);
            }
        }
        return Collections.unmodifiableList(all);
    }
}
