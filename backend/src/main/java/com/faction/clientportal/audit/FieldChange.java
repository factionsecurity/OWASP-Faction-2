package com.faction.clientportal.audit;

/** One field's value before and after a change, as shown in the activity log. */
public record FieldChange(String field, String before, String after) {}
