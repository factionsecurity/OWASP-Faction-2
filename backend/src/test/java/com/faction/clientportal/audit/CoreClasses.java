package com.faction.clientportal.audit;

import java.security.CodeSource;
import java.util.Objects;

/**
 * Tells this project's classes from an edition's. The paid edition runs this suite with its own
 * classes on the classpath and keeps its own cases for them, so the checks here that walk every
 * handler or descriptor skip the edition's classes — found by where they were loaded from, since
 * this project must not name another's packages. Framework classes count as this project's.
 */
final class CoreClasses {

    private CoreClasses() {
    }

    /** False only for an edition's own class: one of the application's, loaded from somewhere else. */
    static boolean contains(Class<?> type) {
        return !type.getName().startsWith("com.faction.clientportal.")
                || Objects.equals(sourceOf(type), sourceOf(ActivityLogInterceptor.class));
    }

    private static String sourceOf(Class<?> type) {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        return source == null || source.getLocation() == null ? null : source.getLocation().toString();
    }
}
