package com.faction.clientportal.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * How the activity log describes a write handler. Optional: every write handler is logged whether
 * or not it carries this, with defaults taken from the HTTP method and the controller's name. On a
 * method it wins over the same annotation on the controller class, attribute by attribute.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface LogActivity {

    /** The record type label, e.g. {@code "vulnerability"}. Empty means the default. */
    String type() default "";

    /** A past-tense verb, e.g. {@code "closed"}. Empty means the default. */
    String verb() default "";

    /** True for a write handler that changes nothing worth recording. */
    boolean exclude() default false;
}
