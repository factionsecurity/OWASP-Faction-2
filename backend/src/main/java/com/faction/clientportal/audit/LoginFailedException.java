package com.faction.clientportal.audit;

import com.faction.clientportal.model.User;
import org.springframework.security.authentication.BadCredentialsException;

/**
 * A failed password sign-in, carrying why and for which account so it can be logged. It is a
 * {@link BadCredentialsException}, so the response the caller sees is unchanged.
 */
public class LoginFailedException extends BadCredentialsException {

    private final transient UserAccessLog.FailureReason reason;
    private final transient User user;

    public LoginFailedException(String message, UserAccessLog.FailureReason reason, User user) {
        super(message);
        this.reason = reason;
        this.user = user;
    }

    public UserAccessLog.FailureReason reason() {
        return reason;
    }

    /** The account the name matched, or null when it matched none. */
    public User user() {
        return user;
    }
}
