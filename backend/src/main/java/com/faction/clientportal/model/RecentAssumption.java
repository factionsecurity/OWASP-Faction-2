package com.faction.clientportal.model;

/**
 * One role a super admin recently viewed the app as, kept on their {@link User} so the role picker
 * can offer it again. A record, so two entries for the same role, organization and sub-organization
 * are equal.
 */
public record RecentAssumption(String roleId, String organizationId, String subOrganizationId) {
}
