package com.faction.clientportal.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;

/** The one living survey for an application and template; assessments link to it by request rows. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "application_surveys",
    uniqueConstraints = @UniqueConstraint(name = "uq_application_surveys_app_template",
        columnNames = {"application_id", "template_id"}),
    indexes = @Index(name = "idx_application_surveys_applicationid", columnList = "application_id"))
public class ApplicationSurvey {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    private String applicationId;

    private String templateId;

    private String templateName;

    private SurveyStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<SurveyResponse> responses;

    private String completedBy;

    private Instant completedAt;

    private String previousCompletedBy;

    private Instant previousCompletedAt;

    @Builder.Default
    private boolean baselineSet = false;

    private Instant reopenedAt;

    private String createdBy;

    private String lastUpdatedBy;

    private Instant createdAt;

    private Instant updatedAt;
}
