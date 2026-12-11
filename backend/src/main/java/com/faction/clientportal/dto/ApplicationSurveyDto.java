package com.faction.clientportal.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/** An application's survey. {@code responses} is null in list views. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApplicationSurveyDto {
    private String id;
    private String applicationId;
    private String templateId;
    private String templateName;
    private boolean templateActive;
    private String status;
    private List<SurveyResponseDto> responses;
    private int changedCount;
    private String completedBy;
    private Instant completedAt;
    private Instant reopenedAt;
    private String lastRequestedAssessmentId;
    private String lastRequestedAssessmentName;
    private List<AssessmentSurveyRequestDto> requests;
    private boolean canEdit;
    private Instant createdAt;
    private Instant updatedAt;
}
