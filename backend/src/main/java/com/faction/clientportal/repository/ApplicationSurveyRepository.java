package com.faction.clientportal.repository;

import com.faction.clientportal.model.ApplicationSurvey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ApplicationSurveyRepository extends JpaRepository<ApplicationSurvey, String> {

    List<ApplicationSurvey> findByApplicationIdOrderByCreatedAtAsc(String applicationId);

    Optional<ApplicationSurvey> findByApplicationIdAndTemplateId(String applicationId, String templateId);

    List<ApplicationSurvey> findByApplicationIdIn(Collection<String> applicationIds);

    /**
     * Applications with a survey answer matching the pattern. Answers only, never question text.
     * The caller passes an already lower-cased pattern escaped with LikeEscaper ('!' escape).
     */
    @Query(value = "SELECT DISTINCT s.application_id FROM application_surveys s WHERE EXISTS "
            + "(SELECT 1 FROM jsonb_array_elements(s.responses) r WHERE LOWER(r->>'answer') LIKE :pattern ESCAPE '!')",
            nativeQuery = true)
    List<String> findApplicationIdsWithAnswerLike(@Param("pattern") String pattern);
}
