package com.faction.clientportal.service;

import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.security.AssumedRole;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The caller, effectively: the user whose {@code isInternal}, {@code organizationIds} and
 * {@code subOrganizationIds} decide what a request may see.
 *
 * <p>Without an assumed role, or with an internal one, that is the caller's own row. While a super
 * admin views the app as a client role, it is a <em>detached copy</em> of their row that is an
 * external member of the chosen organization — or of the chosen sub-organization only. The copy is
 * never the managed entity, so nothing done to it can be flushed onto the admin's account.
 *
 * <p>An assumed organization or sub-organization that no longer exists (or a sub-organization that
 * is not in the assumed organization) grants no membership at all: the view shows less, never more.
 */
@Service
@RequiredArgsConstructor
public class EffectiveUserService {

    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final SubOrganizationRepository subOrganizationRepository;

    /** The effective caller for {@code authentication}; empty when there is no matching user row. */
    public Optional<User> resolve(Authentication authentication) {
        if (authentication == null) return Optional.empty();
        Optional<User> real = userRepository.findByUsername(authentication.getName());
        return AssumedRole.from(authentication)
                .map(assumed -> real.map(u -> overlay(u, assumed)))
                .orElse(real);
    }

    /**
     * For services that are handed only the caller's username: the user named {@code username},
     * seen through the current request's assumed role when the request is theirs. Any other
     * username (or no request at all — schedulers, async work) resolves to the plain row.
     */
    public Optional<User> resolve(String username) {
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && username != null && username.equals(current.getName())) {
            return resolve(current);
        }
        return username == null ? Optional.empty() : userRepository.findByUsername(username);
    }

    /**
     * {@code real} as seen under {@code assumed}: unchanged for an internal assumption; otherwise a
     * new, detached {@link User} with the same id and username, {@code isInternal = false}, and the
     * chosen organization — or only the chosen sub-organization — as its sole membership.
     */
    public User overlay(User real, AssumedRole assumed) {
        if (assumed == null || !assumed.external()) return real;

        List<String> organizationIds = new ArrayList<>();
        List<String> subOrganizationIds = new ArrayList<>();
        if (organizationRepository.existsById(assumed.organizationId())) {
            if (assumed.subOrganizationId() == null) {
                organizationIds.add(assumed.organizationId());
            } else if (subOrganizationRepository.findById(assumed.subOrganizationId())
                    .map(SubOrganization::getOrganizationId)
                    .filter(assumed.organizationId()::equals)
                    .isPresent()) {
                subOrganizationIds.add(assumed.subOrganizationId());
            }
        }

        // toBuilder copies field references, so every collection is copied too: the managed
        // entity's lists must not be reachable through the overlay.
        return real.toBuilder()
                .isInternal(false)
                .assumedExternalView(true)
                .organizationIds(organizationIds)
                .subOrganizationIds(subOrganizationIds)
                .roleIds(copy(real.getRoleIds()))
                .teamIds(copy(real.getTeamIds()))
                .recentAssumedRoles(copy(real.getRecentAssumedRoles()))
                .build();
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }
}
