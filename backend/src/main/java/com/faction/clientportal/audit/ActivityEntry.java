package com.faction.clientportal.audit;

import java.util.List;

/** Everything one activity log row records, before it is stored. */
public record ActivityEntry(String actorId, String actorUsername, UserActivityLog.Via via, String viaName,
                            String viewingAs, String verb, String recordType, String recordId,
                            String recordName, String context, List<FieldChange> changes,
                            String ipAddress) {}
