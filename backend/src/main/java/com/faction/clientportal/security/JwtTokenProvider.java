package com.faction.clientportal.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Component
public class JwtTokenProvider {

    private final SecretKey secretKey;
    private final long validityInMilliseconds;

    public JwtTokenProvider(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration}") long validityInMilliseconds) {
        this.secretKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.validityInMilliseconds = validityInMilliseconds;
    }

    public String generateToken(String username, Collection<? extends GrantedAuthority> authorities) {
        List<String> roles = authorities.stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toList());

        Date now = new Date();
        Date validity = new Date(now.getTime() + validityInMilliseconds);

        return Jwts.builder()
                .subject(username)
                .claim("authorities", roles)
                .issuedAt(now)
                .expiration(validity)
                .signWith(secretKey)
                .compact();
    }

    /**
     * Token for a super admin viewing the app as another role. Carries only the
     * given authorities and never outlives {@code notAfter}.
     */
    public String generateAssumedToken(String username, Collection<String> authorities,
                                       AssumedRole assumed, Date notAfter) {
        Date now = new Date();
        Date validity = new Date(Math.min(now.getTime() + validityInMilliseconds, notAfter.getTime()));

        var builder = Jwts.builder()
                .subject(username)
                .claim("authorities", List.copyOf(authorities))
                .claim("assumedRoleId", assumed.roleId());
        if (assumed.organizationId() != null) {
            builder.claim("assumedOrgId", assumed.organizationId());
        }
        if (assumed.subOrganizationId() != null) {
            builder.claim("assumedSubOrgId", assumed.subOrganizationId());
        }
        return builder.issuedAt(now)
                .expiration(validity)
                .signWith(secretKey)
                .compact();
    }

    public Optional<AssumedRole> getAssumedRole(String token) {
        Claims claims = parseClaims(token);
        String roleId = claims.get("assumedRoleId", String.class);
        if (roleId == null) {
            return Optional.empty();
        }
        return Optional.of(new AssumedRole(roleId,
                claims.get("assumedOrgId", String.class),
                claims.get("assumedSubOrgId", String.class)));
    }

    public Date getExpiration(String token) {
        return parseClaims(token).getExpiration();
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token);
            return true;
        } catch (Exception e) {
            log.error("Invalid JWT token: {}", e.getMessage());
            return false;
        }
    }

    public String getUsername(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claims.getSubject();
    }

    @SuppressWarnings("unchecked")
    public List<String> getAuthorities(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(secretKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return (List<String>) claims.get("authorities");
    }

    public long getValidityInMilliseconds() {
        return validityInMilliseconds;
    }
}
