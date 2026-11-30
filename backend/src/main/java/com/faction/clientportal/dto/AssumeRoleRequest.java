package com.faction.clientportal.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The role a super admin wants to view the app as. An external role needs an organization and
 * may narrow it to one of that organization's sub-organizations; an internal role takes neither.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AssumeRoleRequest {

    @NotBlank
    private String roleId;

    private String organizationId;

    private String subOrganizationId;
}
