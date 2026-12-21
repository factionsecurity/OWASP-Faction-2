package com.faction.clientportal.exception;

/** An extension refused the import before anything was written. Maps to HTTP 422. */
public class ImportRefusedException extends RuntimeException {

    public ImportRefusedException(String message) {
        super(message);
    }
}
