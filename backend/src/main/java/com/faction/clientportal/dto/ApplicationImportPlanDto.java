package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * What a CSV application sync would do, computed without writing anything. The fingerprint
 * identifies the status changes the uploader must confirm; the import is given it back and
 * refuses to run when the changes it would now make differ.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApplicationImportPlanDto {

    private int toCreate;
    private int toUpdate;
    /** Rows that match nothing and may not create an application. */
    private int skipped;

    @Builder.Default
    private List<ApplicationImportResultDto.RowError> errors = new ArrayList<>();

    /** Existing applications whose status the file would move to or away from retired. */
    @Builder.Default
    private List<Decommission> decommissions = new ArrayList<>();

    /** SHA-256 hex of the sorted {@code applicationId|action} lines; of nothing when there are none. */
    private String fingerprint;

    /** Shown with the plan; set by an extension, may be null. */
    private String note;

    /** When present the import is refused and nothing is written; may be null. */
    private Refusal refusal;

    /** One existing application the file would retire or restore; {@code hint} may be null. */
    public record Decommission(String applicationId, String name, String appId,
                               String fileStatus, String factionStatus, String action, String hint) {
    }

    /**
     * Why the import may not run, and the applications concerned. {@code overrideLabel} is the text
     * of the acknowledgement that lets an authorized uploader proceed; may be null.
     */
    public record Refusal(String message, boolean overridable, List<Listed> applications, String overrideLabel) {
    }

    public record Listed(String applicationId, String name, String appId, String organization) {
    }
}
