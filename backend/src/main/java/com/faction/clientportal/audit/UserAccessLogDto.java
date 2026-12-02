package com.faction.clientportal.audit;

import java.time.LocalDateTime;

/** One row of the user access log as the API shows it. */
public record UserAccessLogDto(String id, LocalDateTime createdAt, UserAccessLog.Event event,
                               UserAccessLog.Method method, String userId, String username,
                               UserAccessLog.FailureReason failureReason, String ipAddress,
                               String userAgent) {

    public static UserAccessLogDto from(UserAccessLog log) {
        return new UserAccessLogDto(log.getId(), log.getCreatedAt(), log.getEvent(), log.getMethod(),
                log.getUserId(), log.getUsername(), log.getFailureReason(), log.getIpAddress(),
                log.getUserAgent());
    }
}
