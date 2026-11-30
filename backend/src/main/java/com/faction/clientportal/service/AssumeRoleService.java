package com.faction.clientportal.service;

import com.faction.clientportal.dto.AssumeRoleOptionsDto;
import com.faction.clientportal.dto.AssumeRoleRequest;
import com.faction.clientportal.dto.AssumeRoleResponse;
import com.faction.clientportal.dto.AssumedRoleDto;
import com.faction.clientportal.dto.RoleAssumptionLogDto;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.RecentAssumption;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.RoleAssumptionLog;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.User;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.RoleAssumptionLogRepository;
import com.faction.clientportal.repository.RoleRepository;
import com.faction.clientportal.repository.SubOrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.security.AssumedRole;
import com.faction.clientportal.security.JwtTokenProvider;
import com.faction.clientportal.security.RequiresPermissionAuthorizationManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * A super admin viewing the app as another role: issuing the assumed token, remembering recent
 * choices, describing the current assumption, and logging assume and resume.
 *
 * <p>The only write to the admin's own row is the recent list, and it is always made on the row
 * loaded from the repository, never on the effective (possibly detached overlay) user.
 */
@Service
@RequiredArgsConstructor
public class AssumeRoleService {

    private static final String SUPER_ADMIN = RequiresPermissionAuthorizationManager.SUPER_ADMIN;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final OrganizationRepository organizationRepository;
    private final SubOrganizationRepository subOrganizationRepository;
    private final RoleAssumptionLogRepository roleAssumptionLogRepository;
    private final JwtTokenProvider jwtTokenProvider;

    /**
     * Validates {@code request}, issues a token carrying exactly the role's permissions that expires
     * no later than {@code notAfter}, and records the choice in the recent list and the log.
     */
    @Transactional
    public AssumeRoleResponse assume(String username, AssumeRoleRequest request, Date notAfter) {
        User admin = realUser(username);

        Role role = roleRepository.findById(request.getRoleId())
                .orElseThrow(() -> badRequest("Unknown role."));
        if (permissions(role).contains(SUPER_ADMIN)) {
            throw badRequest("A role holding super_admin cannot be assumed.");
        }

        String organizationId = blankToNull(request.getOrganizationId());
        String subOrganizationId = blankToNull(request.getSubOrganizationId());
        Organization organization = null;
        SubOrganization subOrganization = null;
        if (role.isExternalRole()) {
            if (organizationId == null) {
                throw badRequest("A client role is viewed as a member of an organization; choose one.");
            }
            organization = organizationRepository.findById(organizationId)
                    .orElseThrow(() -> badRequest("Unknown organization."));
            if (subOrganizationId != null) {
                subOrganization = subOrganizationRepository.findById(subOrganizationId)
                        .filter(sub -> organizationId.equals(sub.getOrganizationId()))
                        .orElseThrow(() -> badRequest("That sub-organization is not part of the organization."));
            }
        } else if (organizationId != null || subOrganizationId != null) {
            throw badRequest("An internal role is not viewed through an organization.");
        }

        AssumedRole assumed = new AssumedRole(role.getId(), organizationId, subOrganizationId);
        List<String> authorities = List.copyOf(new LinkedHashSet<>(permissions(role)));
        String token = jwtTokenProvider.generateAssumedToken(admin.getUsername(), authorities, assumed, notAfter);

        admin.setRecentAssumedRoles(RecentAssumptions.push(admin.getRecentAssumedRoles(),
                new RecentAssumption(role.getId(), organizationId, subOrganizationId)));
        userRepository.save(admin);

        AssumedRoleDto dto = AssumedRoleDto.builder()
                .roleId(role.getId())
                .roleName(role.getName())
                .organizationId(organizationId)
                .organizationName(organization == null ? null : organization.getName())
                .subOrganizationId(subOrganizationId)
                .subOrganizationName(subOrganization == null ? null : subOrganization.getName())
                .readOnly(assumed.external())
                .build();
        log(admin, RoleAssumptionLog.Action.ASSUME, dto);

        return AssumeRoleResponse.builder()
                .token(token)
                .username(admin.getUsername())
                .authorities(authorities)
                .isInternal(!assumed.external() && Boolean.TRUE.equals(admin.getIsInternal()))
                .assumed(dto)
                .build();
    }

    /** Records that {@code username} went back to their own role. */
    @Transactional
    public void resume(String username) {
        log(realUser(username), RoleAssumptionLog.Action.RESUME, null);
    }

    /** The picker's recent shortcuts (resolvable ones only) and every role that may be assumed. */
    @Transactional(readOnly = true)
    public AssumeRoleOptionsDto options(String username) {
        List<RecentAssumption> stored = realUser(username).getRecentAssumedRoles();
        List<AssumedRoleDto> recent = stored == null ? List.of() : stored.stream()
                .map(entry -> describe(new AssumedRole(
                        entry.roleId(), entry.organizationId(), entry.subOrganizationId())))
                .filter(AssumeRoleService::stillExists)
                .toList();

        List<AssumeRoleOptionsDto.RoleOption> roles = roleRepository.findAll(Sort.by("name")).stream()
                .filter(role -> !permissions(role).contains(SUPER_ADMIN))
                .map(role -> AssumeRoleOptionsDto.RoleOption.builder()
                        .id(role.getId())
                        .name(role.getName())
                        .description(role.getDescription())
                        .externalRole(role.isExternalRole())
                        .build())
                .toList();

        return AssumeRoleOptionsDto.builder().recent(recent).roles(roles).build();
    }

    /** {@code assumed} with names resolved; a name is null when what it names no longer exists. */
    @Transactional(readOnly = true)
    public AssumedRoleDto describe(AssumedRole assumed) {
        return AssumedRoleDto.builder()
                .roleId(assumed.roleId())
                .roleName(roleRepository.findById(assumed.roleId()).map(Role::getName).orElse(null))
                .organizationId(assumed.organizationId())
                .organizationName(assumed.organizationId() == null ? null
                        : organizationRepository.findById(assumed.organizationId())
                                .map(Organization::getName).orElse(null))
                .subOrganizationId(assumed.subOrganizationId())
                .subOrganizationName(assumed.subOrganizationId() == null ? null
                        : subOrganizationRepository.findById(assumed.subOrganizationId())
                                .map(SubOrganization::getName).orElse(null))
                .readOnly(assumed.external())
                .build();
    }

    /** One page of the assumption log, newest first. */
    @Transactional(readOnly = true)
    public Page<RoleAssumptionLogDto> log(int page, int size) {
        return roleAssumptionLogRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(page, size))
                .map(RoleAssumptionLogDto::from);
    }

    private void log(User admin, RoleAssumptionLog.Action action, AssumedRoleDto assumed) {
        RoleAssumptionLog.RoleAssumptionLogBuilder entry = RoleAssumptionLog.builder()
                .userId(admin.getId())
                .username(admin.getUsername())
                .action(action)
                .createdAt(LocalDateTime.now());
        if (assumed != null) {
            entry.roleId(assumed.getRoleId())
                    .roleName(assumed.getRoleName())
                    .organizationId(assumed.getOrganizationId())
                    .organizationName(assumed.getOrganizationName())
                    .subOrganizationId(assumed.getSubOrganizationId())
                    .subOrganizationName(assumed.getSubOrganizationName());
        }
        roleAssumptionLogRepository.save(entry.build());
    }

    /** The caller's own row: the one place the recent list is read from and written to. */
    private User realUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new AccessDeniedException("Only a user account can assume a role."));
    }

    private static boolean stillExists(AssumedRoleDto dto) {
        return dto.getRoleName() != null
                && (dto.getOrganizationId() == null || dto.getOrganizationName() != null)
                && (dto.getSubOrganizationId() == null || dto.getSubOrganizationName() != null);
    }

    private static List<String> permissions(Role role) {
        return role.getPermissions() == null ? List.of() : role.getPermissions();
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value : null;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
