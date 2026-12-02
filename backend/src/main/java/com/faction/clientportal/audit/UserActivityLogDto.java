package com.faction.clientportal.audit;

import java.time.LocalDateTime;
import java.util.List;

/** One row of the user activity log as the API shows it. */
public record UserActivityLogDto(String id, LocalDateTime createdAt, String username, UserActivityLog.Via via,
                                 String viaName, String viewingAs, String verb, String recordType,
                                 String recordId, String recordName, String context, String summary,
                                 List<FieldChange> changes, String ipAddress) {

    public static UserActivityLogDto from(UserActivityLog log) {
        return new UserActivityLogDto(log.getId(), log.getCreatedAt(), log.getActorUsername(), log.getVia(),
                log.getViaName(), log.getViewingAs(), log.getVerb(), log.getRecordType(), log.getRecordId(),
                log.getRecordName(), log.getContext(), log.getSummary(),
                log.getChanges() == null ? List.of() : log.getChanges(), log.getIpAddress());
    }
}
