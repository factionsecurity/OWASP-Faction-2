package com.faction.clientportal.service.ai;

/**
 * A delegated provider cannot answer until the user does something first, such as linking an account.
 * Carries which action is needed so the caller can tell the user instead of reporting a failure.
 */
public class DelegatedAiActionRequiredException extends RuntimeException {

    public enum Action { CONNECT_ACCOUNT, CHOOSE_MODEL, NOT_ENTITLED, BUSY, INTERRUPTED }

    private final Action action;
    private final String delegateKey;

    public DelegatedAiActionRequiredException(Action action, String delegateKey, String message) {
        super(message);
        this.action = action;
        this.delegateKey = delegateKey;
    }

    public Action getAction() {
        return action;
    }

    public String getDelegateKey() {
        return delegateKey;
    }
}
