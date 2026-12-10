package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** An assessment's request on an application survey, joined to the survey's current state. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AssessmentSurveyRequestDto {
    private String id;
    private String assessmentId;
    private String assessmentName;
    private String applicationId;
    private String applicationSurveyId;
    private String templateId;
    private String templateName;
    private String surveyStatus;
    private int changedCount;
    private String requestedBy;
    private Instant requestedAt;
    private String confirmedBy;
    private Instant confirmedAt;
}
