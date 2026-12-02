package com.faction.clientportal.audit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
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
 *
 * <p>Whatever is worked out late — the name, the context line, the changes — is worked out the
 * first time it is read, and kept.
 */
@Slf4j
public final class ActivityContext {

    /** The request attribute the context lives under. */
    static final String ATTRIBUTE = ActivityContext.class.getName();

    private final String declaredType;
    private final String idFromPath;
    private final String toField;
    private final String toRecord;
    private String verb;
    private String recordType;
    private String recordId;
    private String recordName;
    private Supplier<String> nameLater;
    private String namePrefix;
    private String contextLine;
    private Supplier<String> contextLater;
    private final List<FieldChange> changes = new ArrayList<>();
    private final List<Supplier<FieldChange>> changesLater = new ArrayList<>();
    private final List<FieldChange> resolvedLater = new ArrayList<>();
    private Integer count;
    private boolean skipped;

    ActivityContext(String declaredType, String verb, String idFromPath) {
        this(declaredType, verb, idFromPath, null);
    }

    /**
     * @param toField the label of a changed field whose new value ends the summary — {@code "Status"}
     *                makes it read "… to Closed" — or null
     */
    ActivityContext(String declaredType, String verb, String idFromPath, String toField) {
        this(declaredType, verb, idFromPath, toField, null);
    }

    /**
     * @param toRecord the record type the {@code toField} value names — {@code "workflow"} makes it
     *                 read "… to workflow "Standard"" — or null for a plain value
     */
    ActivityContext(String declaredType, String verb, String idFromPath, String toField, String toRecord) {
        this.declaredType = declaredType;
        this.verb = verb;
        this.idFromPath = idFromPath;
        this.toField = toField == null || toField.isBlank() ? null : toField;
        this.toRecord = toRecord == null || toRecord.isBlank() ? null : toRecord;
    }

    /**
     * The context of an action logged outside the interceptor — an MCP tool call — while it runs on
     * this thread. It wins over the request's, so the request that carries the call (the MCP
     * gateway's) never takes the call's records.
     */
    private static final ThreadLocal<ActivityContext> STANDALONE = new ThreadLocal<>();

    /**
     * The context of the change being made: a standalone action's while one runs on this thread,
     * otherwise the current request's; empty outside both.
     */
    public static Optional<ActivityContext> current() {
        ActivityContext standalone = STANDALONE.get();
        if (standalone != null) return Optional.of(standalone);
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) return Optional.empty();
        return Optional.ofNullable(attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST))
                .filter(ActivityContext.class::isInstance)
                .map(ActivityContext.class::cast);
    }

    /**
     * Runs {@code body} with {@code context} as the {@linkplain #current() current} one on this
     * thread, and puts back whatever was current before, however {@code body} ends. Each call is
     * its own context: two in a row are two actions, never one.
     */
    static <T> T runWith(ActivityContext context, Supplier<T> body) {
        ActivityContext previous = STANDALONE.get();
        STANDALONE.set(context);
        try {
            return body.get();
        } finally {
            if (previous == null) {
                STANDALONE.remove();
            } else {
                STANDALONE.set(previous);
            }
        }
    }

    /**
     * Adds one change to the row the current request writes, when it writes one — for what no
     * described record carries, such as the person added to a team.
     */
    public static void changed(String field, String before, String after) {
        current().ifPresent(context -> context.change(field, before, after));
    }

    /**
     * Adds detail to the row the current request writes, when it writes one. {@code detail} runs only
     * inside a logged request, so a lookup made only for the log costs nothing elsewhere; and whatever
     * it throws is logged and dropped, so working out detail can never fail the action itself.
     */
    public static void whenLogged(Consumer<ActivityContext> detail) {
        current().ifPresent(context -> {
            try {
                detail.accept(context);
            } catch (RuntimeException e) {
                log.error("Could not add detail to an activity log entry", e);
            }
        });
    }

    /** Adds one change to this row. */
    public void change(String field, String before, String after) {
        changes(List.of(new FieldChange(field, before, after)));
    }

    /** Names the record the change is about. See the class comment for which call wins. */
    public void record(String type, String id, String name) {
        if (count != null) return;
        if (recordType == null) {
            set(type, id, name);
        } else if (Objects.equals(recordType, type) && Objects.equals(recordId, id)) {
            if (name != null) recordName = name;
        } else if (!Objects.equals(recordType, declaredType) && Objects.equals(type, declaredType)) {
            set(type, id, name);
            dropDetail();
        }
    }

    /**
     * This request acted on {@code count} records of its type at once — an import, a bulk change —
     * so the row says how many, and names none of them: whatever record was named before, or is
     * named after, is dropped along with its context and changes.
     */
    public void count(int count) {
        this.count = count;
        recordType = null;
        recordId = null;
        recordName = null;
        nameLater = null;
        namePrefix = null;
        dropDetail();
    }

    /** How many records the request acted on, when it acted on many at once; otherwise null. */
    public Integer count() {
        return count;
    }

    /** True when {@code type}/{@code id} is the record this row is about. */
    boolean isPrimary(String type, String id) {
        return count == null && Objects.equals(recordType, type) && Objects.equals(recordId, id);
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
        nameLater = null;
        namePrefix = null;
    }

    private void dropDetail() {
        changes.clear();
        changesLater.clear();
        resolvedLater.clear();
        contextLine = null;
        contextLater = null;
    }

    /**
     * The primary record's name, worked out when the row is written because it comes from another
     * record — a retest is named after its vulnerability. A name given to {@link #record} wins.
     */
    void nameLater(Supplier<String> name) {
        if (count == null) this.nameLater = name;
    }

    /** A word the summary puts before the name: {@code "for"} reads {@code retest for "SQL injection"}. */
    void namePrefix(String prefix) {
        if (count == null) this.namePrefix = prefix;
    }

    String namePrefix() {
        return namePrefix;
    }

    /** Where the record sits, e.g. {@code "Acme Web / Q4 Pentest"}. */
    public void context(String contextLine) {
        if (count == null) this.contextLine = contextLine;
    }

    /**
     * The context line, worked out only when the row is written — after the action, outside its
     * flush — so it may read other records. A line set with {@link #context(String)} wins.
     */
    void contextLater(Supplier<String> contextLine) {
        if (count == null) this.contextLater = contextLine;
    }

    /** Field changes on the primary record; dropped if another record later becomes the primary. */
    public void changes(List<FieldChange> changes) {
        if (changes != null && count == null) this.changes.addAll(changes);
    }

    /** As {@link #changes(List)}, each change worked out only when the row is written. */
    void changesLater(List<Supplier<FieldChange>> changes) {
        if (changes != null && count == null) this.changesLater.addAll(changes);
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
        if (count != null) return null;
        if (recordType == null || (recordId == null && Objects.equals(recordType, declaredType))) {
            return recordId != null ? recordId : idFromPath;
        }
        return recordId;
    }

    public String recordName() {
        if (recordName == null && nameLater != null) {
            Supplier<String> later = nameLater;
            nameLater = null;
            recordName = resolve(later, "name");
        }
        return recordName;
    }

    public String contextLine() {
        if (contextLine == null && contextLater != null) {
            Supplier<String> later = contextLater;
            contextLater = null;
            contextLine = resolve(later, "context");
        }
        return contextLine;
    }

    public List<FieldChange> changes() {
        for (Supplier<FieldChange> later : changesLater) {
            FieldChange change = resolve(later, "change");
            if (change != null) resolvedLater.add(change);
        }
        changesLater.clear();
        List<FieldChange> all = new ArrayList<>(changes);
        all.addAll(resolvedLater);
        return Collections.unmodifiableList(all);
    }

    /**
     * The new value of the field the summary ends on ("… to Closed", or "… to workflow "Standard""
     * when it names a record); null when it did not change.
     */
    public String to() {
        if (toField == null) return null;
        String to = null;
        for (FieldChange change : changes()) {
            if (toField.equals(change.field()) && change.after() != null) to = change.after();
        }
        if (to == null || toRecord == null) return to;
        return toRecord + " \"" + to + "\"";
    }

    private static <T> T resolve(Supplier<T> later, String what) {
        try {
            return later.get();
        } catch (Exception e) {
            log.error("Could not work out the {} of an activity log entry", what, e);
            return null;
        }
    }
}
