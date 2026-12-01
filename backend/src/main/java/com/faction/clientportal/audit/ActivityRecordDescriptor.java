package com.faction.clientportal.audit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;

import java.beans.PropertyDescriptor;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * How the activity log describes one kind of record: what to call it, where it sits, and how each of
 * its properties appears when it changes. Declared as a bean — core's in {@code CoreActivityDescriptors},
 * the paid edition's in its own module — and applied by {@link ActivityEntityListener} to every write
 * of that entity made during a logged request.
 *
 * <p>Each property is one of:
 * <ul>
 *   <li>{@code field} — both values shown, each cut to {@value #MAX_VALUE} characters;</li>
 *   <li>{@code longText} — shown only as having changed, so the log never becomes a second copy of
 *       client findings;</li>
 *   <li>{@code secret} — shown only as having changed, and its values are never even read into a
 *       change;</li>
 *   <li>{@code collection} — the items added and removed, by name;</li>
 *   <li>{@code nested} — a value object kept whole in one column (a JSON column), compared property
 *       by property under its own descriptor, so each of its fields is shown — or kept secret — as
 *       that descriptor declares;</li>
 *   <li>{@code ignore} — bookkeeping nobody set (timestamps, counters, derived values): never shown,
 *       and a write that changes only these does not by itself name the record.</li>
 * </ul>
 * A property that is not declared is treated as {@code longText} under a label made from its name,
 * so an unknown property never leaks a value — except on a {@linkplain Builder#namingOnly() naming-only}
 * descriptor, which exists only to name its record and shows none of its properties.
 *
 * <p>Context, field formats and collection resolvers run when the row is written, after the action
 * has completed — never inside Hibernate's flush — so they may read through repositories. The name
 * is read during the flush, from the entity itself, so it must use only the entity's own columns.
 */
@Slf4j
public final class ActivityRecordDescriptor<T> {

    /** How one property appears in the log. */
    public enum Kind { FIELD, LONG_TEXT, SECRET, COLLECTION, NESTED, IGNORE, UNDECLARED }

    static final int MAX_VALUE = 200;
    static final int MAX_COLLECTION = 1000;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private record Property(Kind kind, String label, Function<Object, String> format,
                            ActivityRecordDescriptor<?> nested) {
        Property(Kind kind, String label, Function<Object, String> format) {
            this(kind, label, format, null);
        }
    }

    private final Class<T> entityType;
    private final String recordType;
    private final Function<T, String> name;
    private final boolean nameLater;
    private final String namePrefix;
    private final boolean namingOnly;
    private final Function<T, String> context;
    private final Supplier<T> defaults;
    private final boolean onlyWhenDeclared;
    private final Map<String, Property> properties;

    private ActivityRecordDescriptor(Builder<T> builder) {
        this.entityType = builder.entityType;
        this.recordType = builder.recordType;
        this.name = builder.name;
        this.nameLater = builder.nameLater;
        this.namePrefix = builder.namePrefix;
        this.namingOnly = builder.namingOnly;
        this.context = builder.context;
        this.defaults = builder.defaults;
        this.onlyWhenDeclared = builder.onlyWhenDeclared;
        this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.properties));
    }

    /** Starts describing {@code entityType}, logged as {@code recordType} (e.g. {@code "vulnerability"}). */
    public static <T> Builder<T> of(Class<T> entityType, String recordType) {
        return new Builder<>(entityType, recordType);
    }

    public Class<T> entityType() {
        return entityType;
    }

    public String recordType() {
        return recordType;
    }

    /** The record's name, or null when it has none (a settings record is named by its type). */
    public String nameOf(T entity) {
        return name == null ? null : name.apply(entity);
    }

    public boolean hasName() {
        return name != null;
    }

    /**
     * True when the name comes from another record — a retest is named after its vulnerability — so
     * it is looked up when the row is written rather than read during the flush.
     */
    public boolean namesLater() {
        return nameLater;
    }

    /** The word the summary puts before the name, e.g. {@code "for"}; null for none. */
    public String namePrefix() {
        return namePrefix;
    }

    /** True for a descriptor that only names its record: none of its properties are ever shown. */
    public boolean namingOnly() {
        return namingOnly;
    }

    /** Where the record sits, e.g. {@code "Acme Web / Q4 Pentest"}; null when nothing is declared. */
    public String contextOf(T entity) {
        return context == null ? null : context.apply(entity);
    }

    public boolean hasContext() {
        return context != null;
    }

    /**
     * Hands {@code activity} what is worked out about this record when the row is written: a name
     * that comes from another record, the word before it, and where the record sits.
     */
    void describeLater(ActivityContext activity, T entity) {
        if (nameLater) activity.nameLater(() -> name.apply(entity));
        if (namePrefix != null) activity.namePrefix(namePrefix);
        if (context != null) activity.contextLater(() -> context.apply(entity));
    }

    /** True for a settings record, whose first save is compared with the defaults it replaced. */
    public boolean comparesInsertsWithDefaults() {
        return defaults != null;
    }

    /**
     * True when writes of this record are described only in a request whose handler declares
     * {@link #recordType()}: settings change through their own screens, and a write of them anywhere
     * else — the defaults row created on first read, a counter they keep — is not the change being
     * logged.
     */
    public boolean onlyWhenDeclared() {
        return onlyWhenDeclared;
    }

    /** A fresh record holding the defaults, for {@link #comparesInsertsWithDefaults()}. */
    public T defaults() {
        return defaults == null ? null : defaults.get();
    }

    public Kind kindOf(String property) {
        Property declared = properties.get(property);
        if (declared == null) return namingOnly ? Kind.IGNORE : Kind.UNDECLARED;
        return declared.kind();
    }

    /** The labels of the properties shown with their values. */
    Set<String> fieldLabels() {
        Set<String> labels = new LinkedHashSet<>();
        properties.values().stream().filter(p -> p.kind() == Kind.FIELD).forEach(p -> labels.add(p.label()));
        return labels;
    }

    /** Every property this descriptor decides on, ignored ones included. */
    public Set<String> declaredProperties() {
        return properties.keySet();
    }

    /** The descriptor a {@code nested} property's value is compared by; null for any other property. */
    public ActivityRecordDescriptor<?> nestedFields(String property) {
        Property declared = properties.get(property);
        return declared == null ? null : declared.nested();
    }

    /**
     * The changes between two whole values of this descriptor's type — the old and new value of a
     * {@code nested} property — compared property by property: the declared ones in declaration
     * order, then any undeclared bean property, which shows only that it changed.
     */
    List<Supplier<FieldChange>> diffValues(Object before, Object after) {
        List<String> names = new ArrayList<>(properties.keySet());
        for (PropertyDescriptor bean : BeanUtils.getPropertyDescriptors(entityType)) {
            if (bean.getReadMethod() != null && !"class".equals(bean.getName()) && !names.contains(bean.getName())) {
                names.add(bean.getName());
            }
        }
        return diff(names.toArray(String[]::new), valuesOf(names, before), valuesOf(names, after));
    }

    private Object[] valuesOf(List<String> names, Object value) {
        Object[] values = new Object[names.size()];
        if (value == null) return values;
        for (int i = 0; i < names.size(); i++) {
            PropertyDescriptor bean = BeanUtils.getPropertyDescriptor(entityType, names.get(i));
            if (bean == null || bean.getReadMethod() == null) continue;
            try {
                values[i] = bean.getReadMethod().invoke(value);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot read " + entityType.getSimpleName() + "." + names.get(i), e);
            }
        }
        return values;
    }

    /**
     * The changes between two states of the record, by property name. Each change is resolved when
     * it is called — after the action — and never throws: a format or resolver that fails yields the
     * bare fact that the field changed.
     *
     * <p>Secret and undeclared properties are compared for inequality only. Their values never
     * leave this method. A collection whose items were only reordered has not changed.
     */
    public List<Supplier<FieldChange>> diff(String[] propertyNames, Object[] before, Object[] after) {
        List<Supplier<FieldChange>> changes = new ArrayList<>();
        if (namingOnly) return changes;
        for (int i = 0; i < propertyNames.length; i++) {
            String property = propertyNames[i];
            Property declared = properties.get(property);
            Kind kind = kindOf(property);
            if (kind == Kind.IGNORE) continue;
            Object old = before == null ? null : before[i];
            Object now = after == null ? null : after[i];
            if (Objects.deepEquals(old, now)) continue;
            if (declared == null) {
                // Undeclared: the bare fact that it changed, never its value.
                String label = labelFor(property);
                changes.add(safely(label, () -> new FieldChange(label, null, null)));
                continue;
            }
            if (kind == Kind.NESTED) {
                changes.addAll(declared.nested().diffValues(old, now));
                continue;
            }
            String label = declared.label();
            Supplier<FieldChange> change;
            if (kind == Kind.COLLECTION) {
                List<Object> added = new ArrayList<>(new LinkedHashSet<>(items(now)));
                added.removeAll(items(old));
                List<Object> removed = new ArrayList<>(new LinkedHashSet<>(items(old)));
                removed.removeAll(items(now));
                if (added.isEmpty() && removed.isEmpty()) continue;
                change = collectionChange(label, added, removed, declared.format());
            } else if (kind == Kind.FIELD) {
                change = () -> new FieldChange(label, cut(declared.format().apply(old), MAX_VALUE),
                        cut(declared.format().apply(now), MAX_VALUE));
            } else {
                change = () -> new FieldChange(label, null, null);
            }
            changes.add(safely(label, change));
        }
        return changes;
    }

    /** {@code + a, + b, − c}: what was added, then what was removed, each named by the resolver. */
    private static Supplier<FieldChange> collectionChange(String label, List<Object> added, List<Object> removed,
                                                         Function<Object, String> resolver) {
        return () -> {
            List<Supplier<String>> entries = new ArrayList<>();
            added.forEach(item -> entries.add(() -> "+ " + resolver.apply(item)));
            removed.forEach(item -> entries.add(() -> "− " + resolver.apply(item)));
            return new FieldChange(label, null, joinCapped(entries));
        };
    }

    /**
     * Joins entries up to {@value #MAX_COLLECTION} characters, ending {@code … (+N more)} when cut.
     * Each entry is worked out only when it is reached, so a long list costs no lookups past the cap.
     */
    static String joinCapped(List<Supplier<String>> entries) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            String next = (i == 0 ? "" : ", ") + entries.get(i).get();
            String more = "… (+" + (entries.size() - i) + " more)";
            boolean last = i == entries.size() - 1;
            if (text.length() + next.length() + (last ? 0 : more.length() + 2) > MAX_COLLECTION) {
                return text.append(i == 0 ? "" : ", ").append(more).toString();
            }
            text.append(next);
        }
        return text.toString();
    }

    private static List<Object> items(Object value) {
        if (value == null) return List.of();
        if (value instanceof Collection<?> collection) return new ArrayList<>(collection);
        if (value instanceof Map<?, ?> map) return new ArrayList<>(map.keySet());
        if (value instanceof Object[] array) return new ArrayList<>(List.of(array));
        return List.of(value);
    }

    private static Supplier<FieldChange> safely(String label, Supplier<FieldChange> change) {
        return () -> {
            try {
                return change.get();
            } catch (Exception e) {
                log.error("Could not describe the change to {} for the activity log", label, e);
                return new FieldChange(label, null, null);
            }
        };
    }

    static String cut(String value, int max) {
        if (value == null || value.length() <= max) return value;
        return value.substring(0, max - 1) + "…";
    }

    /** How a value reads when no format is given: enums and booleans in words, times to the minute. */
    static String display(Object value) {
        if (value == null) return null;
        if (value instanceof Enum<?> e) return sentence(e.name().replace('_', ' ').toLowerCase(Locale.ROOT));
        if (value instanceof Boolean b) return b ? "Yes" : "No";
        if (value instanceof LocalDateTime time) return time.format(DATE_TIME);
        if (value instanceof LocalDate date) return date.toString();
        return String.valueOf(value);
    }

    /** {@code plannedRemediationDate} → {@code Planned remediation date}. */
    static String labelFor(String property) {
        return sentence(String.join(" ", property.split("(?<=[a-z0-9])(?=[A-Z])")).toLowerCase(Locale.ROOT));
    }

    private static String sentence(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** Builds an {@link ActivityRecordDescriptor}. Declaring a property twice is a mistake and throws. */
    public static final class Builder<T> {
        private final Class<T> entityType;
        private final String recordType;
        private Function<T, String> name;
        private boolean nameLater;
        private String namePrefix;
        private boolean namingOnly;
        private Function<T, String> context;
        private Supplier<T> defaults;
        private boolean onlyWhenDeclared;
        private final Map<String, Property> properties = new LinkedHashMap<>();

        private Builder(Class<T> entityType, String recordType) {
            this.entityType = Objects.requireNonNull(entityType);
            this.recordType = Objects.requireNonNull(recordType);
        }

        /**
         * The record's name as the log shows it, e.g. a vulnerability's title. Read from the entity's
         * own columns only: it runs inside the flush, where a query or lazy load is not safe.
         */
        public Builder<T> name(Function<T, String> name) {
            this.name = name;
            this.nameLater = false;
            return this;
        }

        /**
         * A name that comes from another record — a retest is named after its vulnerability — so it
         * may read through repositories: it is worked out when the row is written, not in the flush.
         */
        public Builder<T> nameLater(Function<T, String> name) {
            this.name = name;
            this.nameLater = true;
            return this;
        }

        /** A word the summary puts before the name: {@code "for"} reads {@code retest for "SQL injection"}. */
        public Builder<T> namePrefix(String prefix) {
            this.namePrefix = prefix;
            return this;
        }

        /**
         * This descriptor only names its record and says where it sits: no property is ever shown,
         * and only {@link #secret} may be declared, so a secret column is visibly accounted for.
         */
        public Builder<T> namingOnly() {
            this.namingOnly = true;
            return this;
        }

        /** Where the record sits, e.g. {@code "<application> / <assessment>"}. */
        public Builder<T> context(Function<T, String> context) {
            this.context = context;
            return this;
        }

        /**
         * Marks a settings record: described only when the handler declares this record type (see
         * {@link #onlyWhenDeclared()}), and a first save, which inserts it, is shown as changes from
         * these defaults.
         */
        public Builder<T> settings(Supplier<T> defaults) {
            this.defaults = defaults;
            return onlyWhenDeclared();
        }

        /** Describe this record only when the handler declares its record type. */
        public Builder<T> onlyWhenDeclared() {
            this.onlyWhenDeclared = true;
            return this;
        }

        public Builder<T> field(String property, String label) {
            return field(property, label, ActivityRecordDescriptor::display);
        }

        /**
         * A field whose values are shown through {@code format} — e.g. an id resolved to a name. The
         * format is given null for an empty value.
         */
        @SuppressWarnings("unchecked")
        public <V> Builder<T> field(String property, String label, Function<V, String> format) {
            return put(property, new Property(Kind.FIELD, label, value -> format.apply((V) value)));
        }

        public Builder<T> longText(String property, String label) {
            return put(property, new Property(Kind.LONG_TEXT, label, null));
        }

        public Builder<T> secret(String property, String label) {
            return put(property, new Property(Kind.SECRET, label, null));
        }

        public Builder<T> collection(String property, String label) {
            return collection(property, label, ActivityRecordDescriptor::display);
        }

        /** A list (or map, by key) shown as items added and removed, each named by {@code resolver}. */
        @SuppressWarnings("unchecked")
        public <V> Builder<T> collection(String property, String label, Function<V, String> resolver) {
            return put(property, new Property(Kind.COLLECTION, label, item -> resolver.apply((V) item)));
        }

        /**
         * A value object kept whole in one column (a JSON column), shown property by property as
         * {@code fields} declares them — its labels are the ones shown, so they should say which
         * part of the settings they belong to.
         */
        public <V> Builder<T> nested(String property, ActivityRecordDescriptor<V> fields) {
            return put(property, new Property(Kind.NESTED, null, null, Objects.requireNonNull(fields)));
        }

        public Builder<T> ignore(String... properties) {
            for (String property : properties) put(property, new Property(Kind.IGNORE, null, null));
            return this;
        }

        private Builder<T> put(String property, Property spec) {
            if (properties.putIfAbsent(property, spec) != null) {
                throw new IllegalStateException(entityType.getSimpleName() + "." + property + " is declared twice");
            }
            return this;
        }

        public ActivityRecordDescriptor<T> build() {
            if (namingOnly && properties.values().stream().anyMatch(p -> p.kind() != Kind.SECRET)) {
                throw new IllegalStateException(entityType.getSimpleName() + " names its record only: "
                        + "it may declare secrets, nothing else");
            }
            return new ActivityRecordDescriptor<>(this);
        }
    }
}
