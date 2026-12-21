package com.faction.clientportal.service.lifecycle;

import java.util.List;

/**
 * A hook's answer about the existing applications no row of a CSV sync matched: which to retire,
 * a note for the uploader, or a refusal that stops the sync before anything is written.
 *
 * @param decommission applications to retire when the sync is confirmed
 * @param note         shown with the preview; may be null
 * @param refusal      when present the sync is refused; may be null
 */
public record UnmatchedApplications(List<Entry> decommission, String note, Refusal refusal) {

    public static final UnmatchedApplications NONE = new UnmatchedApplications(List.of(), null, null);

    /** One application to retire; {@code fileStatus} is shown as its status in the file, {@code hint} may be null. */
    public record Entry(String applicationId, String fileStatus, String hint) {
    }

    /**
     * Why the sync may not run, and the applications concerned. When {@code overridable}, an
     * authorized uploader may proceed by acknowledging the applications; {@code overrideLabel} is
     * the text of that acknowledgement (may be null, and the UI then uses a generic one).
     */
    public record Refusal(String message, boolean overridable, List<Listed> applications, String overrideLabel) {
    }

    public record Listed(String applicationId, String name, String appId, String organization) {
    }
}
