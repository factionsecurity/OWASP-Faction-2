package com.faction.clientportal.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * Makes a client-role view read-only. A super admin viewing the app as an external role sees what
 * that client sees, but nothing they do there may write: the request runs as the admin, so any write
 * would land under the admin's name, and some (organization edits, profile changes, comments that
 * notify people) would reach real data through the admin's own account rather than the client's.
 *
 * <p>Refusing here, before any controller, keeps that true for every endpoint at once — including
 * ones added later — instead of relying on each service to notice the assumption. An internal
 * assumption is not affected: the writes that role permits are real.
 *
 * <p>Registered right after {@link JwtAuthenticationFilter}, which is where an assumed JWT becomes an
 * {@link AssumedRoleAuthenticationToken} — whether it came from the Authorization header or the
 * media cookie. It is added explicitly to every security chain that accepts JWTs: core's
 * {@code SecurityConfig} and enterprise's {@code McpSecurityConfig}. A new chain that accepts JWTs
 * must add it too; do not rely on Spring Boot also registering this {@code @Component} as a plain
 * servlet filter.
 */
@Component
public class AssumedReadOnlyFilter extends OncePerRequestFilter {

    static final String REFUSAL = "{\"message\":\"Read-only while viewing as a client role.\"}";

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    /**
     * Non-read requests a client-role view may still make, as {@code "METHOD /ant/path"}. Only ones
     * whose handler writes nothing and sends nothing belong here.
     */
    static final List<String> READ_STYLE_REQUESTS = List.of(
            // Clears the media cookie; the JWT is stateless, nothing is stored.
            "POST /api/v1/auth/logout");

    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean clientView = AssumedRole.from(authentication).map(AssumedRole::external).orElse(false);

        if (clientView && !READ_METHODS.contains(request.getMethod()) && !isReadStyle(request)) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(REFUSAL);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isReadStyle(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return READ_STYLE_REQUESTS.stream().anyMatch(entry -> {
            int space = entry.indexOf(' ');
            return entry.substring(0, space).equals(request.getMethod())
                    && pathMatcher.match(entry.substring(space + 1), path);
        });
    }
}
