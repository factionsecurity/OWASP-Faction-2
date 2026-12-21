package com.faction.clientportal.util.reporting;

import com.faction.clientportal.model.FieldType;
import com.faction.clientportal.model.ReportPalette;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Data container holding everything DocxUtils needs to populate a report template.
 * Decouples template-processing logic from Spring/MongoDB context.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportData {

    private String assessmentId;
    private String assessmentName;
    private String applicationId;
    private LocalDateTime startDate;
    private LocalDateTime endDate;

    /** NATIVE, CVSS_31, or CVSS_40 — drives CVSS hyperlink behaviour */
    private String scoringType;

    private String remediationManagerName;
    private String assessmentTypeName;

    private List<ReportUser> assessors;

    /**
     * Assessment-level user-defined field values.
     * Key is the field's variableName; value is the stored content.
     */
    private Map<String, String> fieldValues;

    /**
     * Assessment-level user-defined field types (STRING, RICH_TEXT, DROPDOWN).
     * Key is the field's variableName.
     */
    private Map<String, FieldType> fieldTypes;

    /** Vulnerabilities in display order */
    private List<ReportVulnerability> vulnerabilities;

    /**
     * The report template's colour palette — what each painted colour sentinel resolves to.
     *
     * <p>Read from the template rather than snapshotted onto the assessment, the way CSS and font
     * are. Those snapshots exist for historical reasons and are re-read from the live template on
     * every generation anyway (see {@code applyLiveTemplateStyling}), so a second copy of the
     * palette would only ever be overwritten immediately.
     *
     * <p>Null for a template that has none, which resolves every sentinel to black on white.
     */
    private ReportPalette reportPalette;

    /**
     * The assessment's report sections in template order, or empty when the assessment has
     * none — or when this edition does not include them, in which case every finding renders
     * under the implicit Default section whatever its own section says.
     */
    private List<String> sections;

    /**
     * Inline image bytes keyed by image ID.
     * Used to embed images found in rich-text field content.
     */
    private Map<String, byte[]> inlineImageBytes;

    /**
     * Content-types for inline images, keyed by image ID.
     * Required to build correct data: URIs when embedding images.
     */
    private Map<String, String> inlineImageContentTypes;

    // ── helpers ────────────────────────────────────────────────────────────

    public String getFieldValue(String variableName) {
        if (fieldValues == null || variableName == null) return "";
        return fieldValues.getOrDefault(variableName, "");
    }

    public FieldType getFieldType(String variableName) {
        if (fieldTypes == null || variableName == null) return FieldType.STRING;
        return fieldTypes.getOrDefault(variableName, FieldType.STRING);
    }

    public boolean isCvss31() {
        return "CVSS_31".equals(scoringType);
    }

    // ── inner types ────────────────────────────────────────────────────────

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReportUser {
        private String firstName;
        private String lastName;
        private String email;

        public String getFullName() {
            String f = firstName == null ? "" : firstName.trim();
            String l = lastName == null ? "" : lastName.trim();
            return (f + " " + l).trim();
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ReportVulnerability {
        private String id;
        private String name;

        /**
         * What this installation calls the severity — "Critical" by default, but whatever the
         * terminology config says. This is the string templates render via {@code ${severity}}.
         */
        private String severity;

        /**
         * The unchanging enum name: CRITICAL, HIGH, MEDIUM, LOW, INFORMATIONAL, or "" when unset.
         *
         * <p>Kept separate from {@link #severity} because the DOCX templates key off it — the
         * {@code ${riskCountN}} tallies and the {@code ${[asmtCRITICAL]}} finding loops. Matching
         * those on the display string would mean that renaming Critical to "Sev-1" silently
         * reported zero findings in every report built from an existing template.
         */
        private String severityKey;

        private String likelihood;
        private String impact;
        private Double cvssScore;
        private String cvssString;
        private String assetLocation;
        private String description;
        private String recommendation;
        private String details;
        /** From the finding's latest PASSED/FAILED retest; blank when never retested. */
        private String retestEvidence;
        private String retestResult;
        private LocalDateTime retestDate;
        private String retestedBy;
        private String trackingId;
        /** The finding's Vulnerability ID, e.g. VID-12. */
        private String displayId;
        private LocalDateTime openedAt;
        private LocalDateTime closedAt;
        private LocalDateTime closedInDevAt;
        private LocalDateTime closedInStagingAt;
        private String categoryName;
        /** The report section this finding is filed under; null or blank means Default. */
        private String section;

        /**
         * Vulnerability-level user-defined field values.
         * Key is the field's variableName.
         */
        private Map<String, String> fieldValues;

        /**
         * Vulnerability-level user-defined field types.
         * Key is the field's variableName.
         */
        private Map<String, FieldType> fieldTypes;

        public String getCvssScoreStr() {
            return cvssScore == null ? "" : String.valueOf(cvssScore);
        }

        public boolean isOpen() {
            return closedAt == null;
        }

        public String getFieldValue(String variableName) {
            if (fieldValues == null || variableName == null) return "";
            return fieldValues.getOrDefault(variableName, "");
        }

        public FieldType getFieldType(String variableName) {
            if (fieldTypes == null || variableName == null) return FieldType.STRING;
            return fieldTypes.getOrDefault(variableName, FieldType.STRING);
        }
    }
}
