package com.faction.clientportal.controller.v1;

import com.faction.clientportal.dto.AssumeRoleOptionsDto;
import com.faction.clientportal.dto.AssumeRoleRequest;
import com.faction.clientportal.dto.AssumeRoleResponse;
import com.faction.clientportal.security.ApiKeyAuthenticationFilter;
import com.faction.clientportal.security.AssumedRole;
import com.faction.clientportal.security.JwtTokenProvider;
import com.faction.clientportal.security.MediaAccessCookie;
import com.faction.clientportal.service.AssumeRoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Lets a super admin view the app as another role, and come back.
 *
 * <p>{@code /api/v1/auth/**} is permitAll in the filter chain, so the {@code @PreAuthorize} on each
 * handler is the only gate. An assumed token never carries {@code super_admin} (such roles cannot
 * be assumed), so every call here is made with the admin's original token — also when switching
 * from one assumed role straight to another.
 */
@RestController
@RequestMapping("/api/v1/auth/assume-role")
@RequiredArgsConstructor
@Tag(name = "Assume Role", description = "View the app as another role (super admin only)")
@SecurityRequirement(name = "bearerAuth")
public class AssumeRoleController {

    private static final String BEARER = "Bearer ";

    private final AssumeRoleService assumeRoleService;
    private final JwtTokenProvider jwtTokenProvider;
    private final MediaAccessCookie mediaAccessCookie;

    @PostMapping
    @PreAuthorize("hasAuthority('super_admin')")
    @Operation(summary = "Assume a role",
            description = "Returns a token carrying exactly the chosen role's permissions, expiring no later "
                    + "than the token presented. An external (client) role needs `organizationId` and may "
                    + "narrow it with `subOrganizationId`; the view is then read-only. An internal role takes "
                    + "neither. Roles holding `super_admin` cannot be assumed. The media cookie is switched "
                    + "to the new token, so images and downloads follow the view.")
    public ResponseEntity<AssumeRoleResponse> assume(@Valid @RequestBody AssumeRoleRequest request,
                                                     Authentication authentication,
                                                     HttpServletRequest servletRequest,
                                                     HttpServletResponse servletResponse) {
        String original = originalToken(authentication, servletRequest);
        AssumeRoleResponse response = assumeRoleService.assume(
                authentication.getName(), request, jwtTokenProvider.getExpiration(original));
        setMediaCookie(servletResponse, mediaAccessCookie.issue(response.getToken(), servletRequest));
        return ResponseEntity.ok(response);
    }

    @PostMapping("/resume")
    @PreAuthorize("hasAuthority('super_admin')")
    @Operation(summary = "Resume your own role",
            description = "Called with the original token when leaving an assumed role. Logs the return and "
                    + "switches the media cookie back to the token presented.")
    public ResponseEntity<Map<String, String>> resume(Authentication authentication,
                                                      HttpServletRequest servletRequest,
                                                      HttpServletResponse servletResponse) {
        String original = originalToken(authentication, servletRequest);
        assumeRoleService.resume(authentication.getName());
        setMediaCookie(servletResponse, mediaAccessCookie.issue(original, servletRequest));
        return ResponseEntity.ok(Map.of("message", "Resumed."));
    }

    @GetMapping("/options")
    @PreAuthorize("hasAuthority('super_admin')")
    @Operation(summary = "Role picker options",
            description = "Up to three recent assumptions, newest first, with names resolved (entries whose "
                    + "role, organization or sub-organization no longer exists are left out), and every role "
                    + "that may be assumed, sorted by name.")
    public ResponseEntity<AssumeRoleOptionsDto> options(Authentication authentication) {
        AssumedRole.requireNone(authentication);
        return ResponseEntity.ok(assumeRoleService.options(authentication.getName()));
    }

    /**
     * The signed-in session's own JWT. An assumed token or an API key cannot stand in for it: the
     * assumed token's lifetime is bounded by this one, and the media cookie is set back to it.
     */
    private String originalToken(Authentication authentication, HttpServletRequest request) {
        AssumedRole.requireNone(authentication);
        if (request.getAttribute(ApiKeyAuthenticationFilter.API_KEY_ID_ATTRIBUTE) != null) {
            throw new AccessDeniedException("A role can only be assumed from a signed-in session.");
        }
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            throw new AccessDeniedException("A role can only be assumed from a signed-in session.");
        }
        return header.substring(BEARER.length());
    }

    /**
     * Replaces, rather than adds to, any media cookie already on the response: the JWT filter may
     * have topped it up with the presented token, and that one must not be the cookie that sticks.
     */
    private static void setMediaCookie(HttpServletResponse response, ResponseCookie cookie) {
        response.setHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
