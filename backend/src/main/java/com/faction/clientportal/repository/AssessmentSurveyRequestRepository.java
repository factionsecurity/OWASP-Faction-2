package com.faction.clientportal.repository;

import com.faction.clientportal.model.AssessmentSurveyRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssessmentSurveyRequestRepository extends JpaRepository<AssessmentSurveyRequest, String> {

    List<AssessmentSurveyRequest> findByAssessmentId(String assessmentId);

    List<AssessmentSurveyRequest> findByApplicationSurveyId(String applicationSurveyId);

    List<AssessmentSurveyRequest> findByApplicationSurveyIdAndConfirmedAtIsNull(String applicationSurveyId);

    Optional<AssessmentSurveyRequest> findByAssessmentIdAndApplicationSurveyId(String assessmentId, String applicationSurveyId);

    void deleteByApplicationSurveyId(String applicationSurveyId);

    /** Requests count only while their survey still exists; an orphaned request asks for nothing. */
    String LIVE_SURVEY = "EXISTS (SELECT 1 FROM ApplicationSurvey s WHERE s.id = r.applicationSurveyId)";

    @Query("SELECT DISTINCT r.assessmentId FROM AssessmentSurveyRequest r WHERE r.confirmedAt IS NULL AND " + LIVE_SURVEY)
    List<String> findAssessmentIdsWithOpenRequests();

    /** Assessments that have survey requests and every one of them confirmed. */
    @Query("SELECT r.assessmentId FROM AssessmentSurveyRequest r WHERE " + LIVE_SURVEY
            + " GROUP BY r.assessmentId HAVING SUM(CASE WHEN r.confirmedAt IS NULL THEN 1 ELSE 0 END) = 0")
    List<String> findAssessmentIdsWithAllRequestsConfirmed();

    /** Per-assessment request totals for the given assessments, in one grouped query. */
    @Query("SELECT r.assessmentId AS assessmentId, COUNT(r) AS total, "
            + "SUM(CASE WHEN r.confirmedAt IS NULL THEN 1 ELSE 0 END) AS waiting "
            + "FROM AssessmentSurveyRequest r WHERE r.assessmentId IN :assessmentIds AND " + LIVE_SURVEY
            + " GROUP BY r.assessmentId")
    List<SurveyRequestCounts> countByAssessmentIds(@Param("assessmentIds") Collection<String> assessmentIds);

    /** Per-assessment request totals across every assessment (metrics filter the rows in memory). */
    @Query("SELECT r.assessmentId AS assessmentId, COUNT(r) AS total, "
            + "SUM(CASE WHEN r.confirmedAt IS NULL THEN 1 ELSE 0 END) AS waiting "
            + "FROM AssessmentSurveyRequest r WHERE " + LIVE_SURVEY + " GROUP BY r.assessmentId")
    List<SurveyRequestCounts> countAllByAssessment();

    interface SurveyRequestCounts {
        String getAssessmentId();
        long getTotal();
        long getWaiting();
    }
}
