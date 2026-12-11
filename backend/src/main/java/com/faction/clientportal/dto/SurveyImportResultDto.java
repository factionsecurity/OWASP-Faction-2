package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** What a survey import did (or, on a dry run, would do) for one application. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SurveyImportResultDto {
    private String applicationId;
    private String applicationName;
    /** Null on a dry run that would create the survey. */
    private String surveyId;
    /** CREATED or UPDATED. */
    private String action;
    /** CREATED, UPDATED (questions appended) or UNCHANGED. */
    private String templateAction;
    private List<String> warnings;
    private boolean dryRun;
}
