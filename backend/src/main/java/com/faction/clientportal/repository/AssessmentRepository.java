package com.faction.clientportal.repository;

import com.faction.clientportal.model.Assessment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Repository for Assessment entity.
 * Provides data access methods for assessment management.
 */
@Repository
public interface AssessmentRepository extends JpaRepository<Assessment, String>, AssessmentRepositoryCustom {

    /**
     * Find assessments by application ID
     */
    Page<Assessment> findByApplicationIdAndDeletedAtIsNull(String applicationId, Pageable pageable);

    List<Assessment> findByApplicationIdAndDeletedAtIsNull(String applicationId);

    /**
     * Find assessments by organization ID
     */
    Page<Assessment> findByOrganizationIdAndDeletedAtIsNull(String organizationId, Pageable pageable);

    /**
     * Find assessments by status
     */
    Page<Assessment> findByStatusAndDeletedAtIsNull(String status, Pageable pageable);

    /**
     * Find assessments by application and assessment type
     */
    Page<Assessment> findByApplicationIdAndAssessmentTypeIdAndDeletedAtIsNull(
        String applicationId,
        String assessmentTypeId,
        Pageable pageable
    );

    /**
     * Check if any non-deleted assessments exist for a report template
     */
    boolean existsByReportTemplateIdAndDeletedAtIsNull(String reportTemplateId);

    /**
     * Check if any non-deleted assessments reference a campaign (campaign delete-guard)
     */
    boolean existsByCampaignIdAndDeletedAtIsNull(String campaignId);

    /**
     * Count assessments completed within a period (manager dashboard stats)
     */
    long countByCompletedDateBetweenAndDeletedAtIsNull(java.time.LocalDateTime from, java.time.LocalDateTime to);

    /**
     * Find all assessments using a specific report template
     */
    List<Assessment> findByReportTemplateIdAndDeletedAtIsNull(String reportTemplateId);

    /**
     * Find assessments by assessor
     */
    Page<Assessment> findByAssessorIdAndDeletedAtIsNull(String assessorId, Pageable pageable);

    /**
     * Search assessments by name (case-insensitive, partial match)
     */
    @Query("SELECT a FROM Assessment a WHERE LOWER(a.name) LIKE LOWER(CONCAT(?1, '%')) AND a.deletedAt IS NULL")
    Page<Assessment> searchByName(String namePattern, Pageable pageable);

    /**
     * Find by ID excluding soft-deleted
     */
    Optional<Assessment> findByIdAndDeletedAtIsNull(String id);

    /**
     * Count assessments by status for an organization
     */
    long countByOrganizationIdAndStatusAndDeletedAtIsNull(String organizationId, String status);

    /**
     * Count assessments by application
     */
    long countByApplicationIdAndDeletedAtIsNull(String applicationId);

    /**
     * Find assessments by date range (for calendar view)
     */
    @Query("SELECT a FROM Assessment a WHERE a.startDate <= ?2 AND a.plannedEndDate >= ?1 AND a.deletedAt IS NULL")
    Page<Assessment> findByDateRange(LocalDateTime startDate, LocalDateTime endDate, Pageable pageable);

    /**
     * Find assessments by multiple assessors (supports new assessorIds array)
     */
    @Query(value = "SELECT * FROM assessments WHERE assessor_ids @> CAST(CONCAT('[\"', ?1, '\"]') AS jsonb) AND deleted_at IS NULL",
           countQuery = "SELECT count(*) FROM assessments WHERE assessor_ids @> CAST(CONCAT('[\"', ?1, '\"]') AS jsonb) AND deleted_at IS NULL",
           nativeQuery = true)
    Page<Assessment> findByAssessorIdsContaining(String assessorId, Pageable pageable);

    /**
     * Find assessments by engagement manager
     */
    Page<Assessment> findByEngagementManagerIdAndDeletedAtIsNull(String engagementManagerId, Pageable pageable);

    /**
     * Find assessments by remediation manager
     */
    Page<Assessment> findByRemediationManagerIdAndDeletedAtIsNull(String remediationManagerId, Pageable pageable);

    /**
     * Find conflicting assessments by assessors and date range
     * Used for conflict detection when scheduling
     */
    @Query(value = "SELECT * FROM assessments a WHERE EXISTS (" +
                   "SELECT 1 FROM jsonb_array_elements_text(a.assessor_ids) ae " +
                   "WHERE ae IN (SELECT jsonb_array_elements_text(CAST(?1 AS jsonb)))) " +
                   "AND a.start_date < ?3 AND a.planned_end_date > ?2 AND a.deleted_at IS NULL", nativeQuery = true)
    List<Assessment> findConflictingByAssessors(String assessorIdsJson, LocalDateTime startDate, LocalDateTime endDate);

    /**
     * Find past due assessments (plannedEndDate before currentDate, not deleted).
     * Filtering by completed status is done in the service using workflow config.
     */
    @Query("SELECT a FROM Assessment a WHERE a.plannedEndDate < ?1 AND a.deletedAt IS NULL")
    List<Assessment> findPastDue(LocalDateTime currentDate);

    /**
     * Count assessments by status (excluding deleted)
     */
    long countByStatusAndDeletedAtIsNull(String status);

    /**
     * Count all non-deleted assessments
     */
    long countByDeletedAtIsNull();

    /**
     * All non-deleted assessment counts grouped by workflow and status. Powers the Assessments
     * summary/nav badge with a single grouped query instead of materializing every row. Each element
     * is {@code [workflowId, status, assessmentTypeId, count]}; the caller judges "completed" per workflow.
     */
    @Query("""
            SELECT a.workflowId, a.status, a.assessmentTypeId, count(a) FROM Assessment a
            WHERE a.deletedAt IS NULL
            GROUP BY a.workflowId, a.status, a.assessmentTypeId
            """)
    List<Object[]> countByWorkflowAndStatusGroupedAll();

    /**
     * Membership-scoped variant: grouped counts for the caller's organizations OR the applications
     * their sub-organizations grant — the same predicate the list applies. Both collections must be
     * non-empty; the service short-circuits the empty cases.
     */
    @Query("""
            SELECT a.workflowId, a.status, a.assessmentTypeId, count(a) FROM Assessment a
            WHERE a.deletedAt IS NULL
              AND (a.organizationId IN :orgIds OR a.applicationId IN :applicationIds)
            GROUP BY a.workflowId, a.status, a.assessmentTypeId
            """)
    List<Object[]> countByWorkflowAndStatusGroupedMembership(Collection<String> orgIds, Collection<String> applicationIds);

    /** Grouped counts restricted to the given organizations. */
    @Query("""
            SELECT a.workflowId, a.status, a.assessmentTypeId, count(a) FROM Assessment a
            WHERE a.deletedAt IS NULL
              AND a.organizationId IN :orgIds
            GROUP BY a.workflowId, a.status, a.assessmentTypeId
            """)
    List<Object[]> countByWorkflowAndStatusGroupedOrgs(Collection<String> orgIds);

    /** Owned-scope variant: grouped counts restricted to the given application ids. */
    @Query("""
            SELECT a.workflowId, a.status, a.assessmentTypeId, count(a) FROM Assessment a
            WHERE a.deletedAt IS NULL
              AND a.applicationId IN :applicationIds
            GROUP BY a.workflowId, a.status, a.assessmentTypeId
            """)
    List<Object[]> countByWorkflowAndStatusGroupedOwned(Collection<String> applicationIds);

    /** Same aggregate, restricted to the caller's teams (the {@code assessments:read:team} tier). */
    @Query("""
            SELECT a.workflowId, a.status, a.assessmentTypeId, count(a) FROM Assessment a
            WHERE a.deletedAt IS NULL
              AND a.teamId IN :teamIds
            GROUP BY a.workflowId, a.status, a.assessmentTypeId
            """)
    List<Object[]> countByWorkflowAndStatusGroupedTeam(Collection<String> teamIds);

    /**
     * Same aggregate, restricted to assessments the caller is an assessor on (the
     * {@code assessments:read:assigned} tier). Matches the legacy single {@code assessorId}
     * as well as the {@code assessorIds} list, mirroring the list query.
     */
    @Query(value = """
            SELECT a.workflow_id, a.status, a.assessment_type_id, count(*) FROM assessments a
            WHERE a.deleted_at IS NULL
              AND (a.assessor_id = :assessorId
                   OR a.assessor_ids @> CAST(CONCAT('["', :assessorId, '"]') AS jsonb))
            GROUP BY a.workflow_id, a.status, a.assessment_type_id
            """, nativeQuery = true)
    List<Object[]> countByWorkflowAndStatusGroupedAssigned(String assessorId);

    /**
     * Find all completed assessments (completedDate set) that have not yet had a successor
     * auto-scheduled. Date eligibility is checked per-record in the scheduler service
     * because the window depends on each application's frequency setting.
     */
    @Query("SELECT a FROM Assessment a WHERE a.completedDate IS NOT NULL AND a.autoScheduledSuccessorId IS NULL AND a.deletedAt IS NULL")
    List<Assessment> findCompletedWithNoSuccessor();

    /** Each assessment's workflow id, as {@code [id, workflowId]} rows, for many assessments in one query. */
    @Query("select a.id, a.workflowId from Assessment a where a.id in :ids")
    List<Object[]> findWorkflowIdsByIds(@Param("ids") Collection<String> ids);

    /** {@code [id, applicationId]} pairs for the given assessments, without loading them. */
    @Query("SELECT a.id, a.applicationId FROM Assessment a WHERE a.id IN :ids")
    List<Object[]> findApplicationIdsByIds(@Param("ids") Collection<String> ids);

    /** Non-deleted assessments of one workflow in one status: the "status in use" guard. */
    long countByWorkflowIdAndStatusAndDeletedAtIsNull(String workflowId, String status);

    /** Non-deleted assessments on one workflow: the delete guard. */
    long countByWorkflowIdAndDeletedAtIsNull(String workflowId);

    /** Non-deleted assessment counts per workflow, as {@code [workflowId, count]} rows, for the admin usage view. */
    @Query("select a.workflowId, count(a) from Assessment a where a.deletedAt is null group by a.workflowId")
    List<Object[]> countGroupedByWorkflowId();

    /**
     * Renames an assessment status on one workflow, deleted assessments included so a restored one
     * still has a status its workflow lists. Runs inside the caller's transaction.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Assessment a set a.status = :to where a.workflowId = :workflowId and a.status = :from")
    int renameStatusInWorkflow(@Param("workflowId") String workflowId,
                               @Param("from") String from,
                               @Param("to") String to);
}
