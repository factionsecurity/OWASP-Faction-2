package com.faction.clientportal.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;

import java.util.Collection;

public class AssumedRoleAuthenticationToken extends UsernamePasswordAuthenticationToken {

    private final AssumedRole assumedRole;

    public AssumedRoleAuthenticationToken(Object principal,
                                          Collection<? extends GrantedAuthority> authorities,
                                          AssumedRole assumedRole) {
        super(principal, null, authorities);
        this.assumedRole = assumedRole;
    }

    public AssumedRole getAssumedRole() {
        return assumedRole;
    }
}
