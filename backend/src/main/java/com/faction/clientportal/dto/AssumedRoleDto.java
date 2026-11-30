package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A role a super admin is viewing (or recently viewed) the app as, with names resolved for display.
 * A name is null when what it names has since been deleted; the id is always kept.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssumedRoleDto {

    private String roleId;
    private String roleName;
    private String organizationId;
    private String organizationName;
    private String subOrganizationId;
    private String subOrganizationName;

    /** True for a client-role (external) view, where every write is refused. */
    private boolean readOnly;
}
