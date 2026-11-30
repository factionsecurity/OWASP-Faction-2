package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** What the role picker offers: recent shortcuts and every role that may be assumed. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssumeRoleOptionsDto {

    /** Up to three, newest first; entries naming a deleted role or organization are left out. */
    private List<AssumedRoleDto> recent;

    /** Every role without {@code super_admin}, sorted by name. */
    private List<RoleOption> roles;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RoleOption {
        private String id;
        private String name;
        private String description;
        private boolean externalRole;
    }
}
