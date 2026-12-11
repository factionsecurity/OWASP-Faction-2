package com.faction.clientportal.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Links an assessment to an application survey; confirmed once the assessment's owner has signed it off. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "assessment_survey_requests",
    uniqueConstraints = @UniqueConstraint(name = "uq_assessment_survey_requests",
        columnNames = {"assessment_id", "application_survey_id"}),
    indexes = {
        @Index(name = "idx_assessment_survey_requests_assessmentid", columnList = "assessment_id"),
        @Index(name = "idx_assessment_survey_requests_surveyid", columnList = "application_survey_id")
    })
public class AssessmentSurveyRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    private String assessmentId;

    private String applicationSurveyId;

    private String requestedBy;

    private Instant requestedAt;

    private String confirmedBy;

    private Instant confirmedAt;
}
