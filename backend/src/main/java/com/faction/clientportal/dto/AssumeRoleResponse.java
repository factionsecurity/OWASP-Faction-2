package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** The assumed token and what the frontend keeps as the current user while it is active. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssumeRoleResponse {

    private String token;

    private String username;

    /** Exactly the assumed role's permissions. */
    private List<String> authorities;

    /** False for a client-role view; otherwise the admin's own value. */
    private Boolean isInternal;

    private AssumedRoleDto assumed;
}
