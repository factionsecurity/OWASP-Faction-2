package com.faction.clientportal.dto;

import com.faction.clientportal.model.RoleAssumptionLog;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One line of the role assumption log. Names are as they were when the row was written. A
 * {@code RESUME} row names no role: it is written from the admin's own session.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoleAssumptionLogDto {

    private String id;
    private String userId;
    private String username;
    private RoleAssumptionLog.Action action;
    private String roleId;
    private String roleName;
    private String organizationId;
    private String organizationName;
    private String subOrganizationId;
    private String subOrganizationName;
    private LocalDateTime createdAt;

    public static RoleAssumptionLogDto from(RoleAssumptionLog log) {
        return RoleAssumptionLogDto.builder()
                .id(log.getId())
                .userId(log.getUserId())
                .username(log.getUsername())
                .action(log.getAction())
                .roleId(log.getRoleId())
                .roleName(log.getRoleName())
                .organizationId(log.getOrganizationId())
                .organizationName(log.getOrganizationName())
                .subOrganizationId(log.getSubOrganizationId())
                .subOrganizationName(log.getSubOrganizationName())
                .createdAt(log.getCreatedAt())
                .build();
    }
}
