package com.faction.clientportal.service.lifecycle;

/** What {@link ApplicationPurgeService#purge} deleted. */
public record PurgeResult(int assessments, int findings, int retests, int notebookNodes, int storedObjects) {

    /** The application was already gone. */
    public static final PurgeResult NOTHING = new PurgeResult(0, 0, 0, 0, 0);
}
