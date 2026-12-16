package com.faction.clientportal.exception;

/** The import's confirmed plan no longer matches what it would do. Maps to HTTP 409. */
public class ImportPlanChangedException extends RuntimeException {

    public ImportPlanChangedException(String message) {
        super(message);
    }
}
