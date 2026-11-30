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

    /**
     * The path variable that holds the id of the record the row is about, for a path that names
     * more than one — {@code "id"} in {@code /vulnerabilities/{id}/comments/{commentId}}. Empty
     * means the last path variable named {@code id} or ending in {@code Id}. Read on a method only.
     */
    String id() default "";

    /**
     * The label of a changed field whose new value ends the summary: {@code "Status"} makes it read
     * "… changed the status of vulnerability "X" on … to Closed". Adds nothing when that field did
     * not change. Read on a method only.
     */
    String to() default "";

    /**
     * The record type the {@link #to()} value names, when it names a record rather than a state:
     * {@code "workflow"} makes it read "… to workflow "Standard"", so the name cannot be mistaken
     * for part of the sentence. Read on a method only.
     */
    String toRecord() default "";

    /** True for a write handler that changes nothing worth recording. */
    boolean exclude() default false;
}
