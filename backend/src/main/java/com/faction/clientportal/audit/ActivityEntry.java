package com.faction.clientportal.audit;

import java.util.List;

/**
 * Everything one activity log row records, before it is stored.
 *
 * @param namePrefix a word the summary puts before the name ({@code retest for "SQL injection"}), or null
 * @param count      how many records a bulk action acted on, or null for an action on one record
 * @param to         the new value the summary ends on ({@code … to Closed}), or null
 */
public record ActivityEntry(String actorId, String actorUsername, UserActivityLog.Via via, String viaName,
                            String viewingAs, String verb, String recordType, String recordId,
                            String recordName, String context, List<FieldChange> changes,
                            String ipAddress, String namePrefix, Integer count, String to) {

    /** An entry about one record, read in the plain {@code <verb> <type> "<name>" on <context>} form. */
    public ActivityEntry(String actorId, String actorUsername, UserActivityLog.Via via, String viaName,
                         String viewingAs, String verb, String recordType, String recordId,
                         String recordName, String context, List<FieldChange> changes, String ipAddress) {
        this(actorId, actorUsername, via, viaName, viewingAs, verb, recordType, recordId, recordName, context,
                changes, ipAddress, null, null, null);
    }
}
