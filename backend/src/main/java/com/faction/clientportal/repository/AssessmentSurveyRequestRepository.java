package com.faction.clientportal.repository;

import com.faction.clientportal.model.AssessmentSurveyRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface AssessmentSurveyRequestRepository extends JpaRepository<AssessmentSurveyRequest, String> {

    List<AssessmentSurveyRequest> findByAssessmentId(String assessmentId);

    List<AssessmentSurveyRequest> findByApplicationSurveyId(String applicationSurveyId);

    List<AssessmentSurveyRequest> findByApplicationSurveyIdAndConfirmedAtIsNull(String applicationSurveyId);

    Optional<AssessmentSurveyRequest> findByAssessmentIdAndApplicationSurveyId(String assessmentId, String applicationSurveyId);

    void deleteByApplicationSurveyId(String applicationSurveyId);

    @Query("SELECT DISTINCT r.assessmentId FROM AssessmentSurveyRequest r WHERE r.confirmedAt IS NULL")
    List<String> findAssessmentIdsWithOpenRequests();
}
