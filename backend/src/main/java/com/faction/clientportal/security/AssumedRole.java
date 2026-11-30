package com.faction.clientportal.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

import java.util.Optional;

/**
 * The role a super admin is currently viewing the app as. Carried in the JWT and
 * on the {@link AssumedRoleAuthenticationToken}.
 */
public record AssumedRole(String roleId, String organizationId, String subOrganizationId) {

    /** True when the assumed role is an external (organization-scoped) one. */
    public boolean external() {
        return organizationId != null;
    }

    public static Optional<AssumedRole> from(Authentication auth) {
        if (auth instanceof AssumedRoleAuthenticationToken token) {
            return Optional.of(token.getAssumedRole());
        }
        return Optional.empty();
    }

    public static void requireNone(Authentication auth) {
        if (from(auth).isPresent()) {
            throw new AccessDeniedException("Not available while a role is assumed.");
        }
    }
}
