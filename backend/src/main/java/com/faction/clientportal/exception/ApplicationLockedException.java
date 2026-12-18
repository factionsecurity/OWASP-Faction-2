package com.faction.clientportal.exception;

/** The application is read-only, so the requested change was refused. Maps to HTTP 423. */
public class ApplicationLockedException extends RuntimeException {

    public ApplicationLockedException(String message) {
        super(message);
    }
}
