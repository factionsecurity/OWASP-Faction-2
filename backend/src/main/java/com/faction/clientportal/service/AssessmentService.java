package com.faction.clientportal.service;

import com.faction.clientportal.service.lifecycle.ApplicationLockCheck;
import org.springframework.beans.factory.ObjectProvider;
import com.faction.clientportal.dto.*;
import com.faction.clientportal.exception.BusinessRuleException;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.*;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentChecklistRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentSearchCriteria;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.AssessmentTypeRepository;
import com.faction.clientportal.repository.CampaignRepository;
import com.faction.clientportal.repository.ChecklistTemplateRepository;
import com.faction.clientportal.repository.ReportTemplateRepository;
import com.faction.clientportal.repository.TeamRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.security.RequiresPermissionAuthorizationManager;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AssessmentService {

    private final AccessScopeService accessScopeService;
    private final AssessmentRepository assessmentRepository;
    private final ObjectMapper objectMapper;
    private final ReportTemplateRepository reportTemplateRepository;
    private final ApplicationRepository applicationRepository;
    private final AssessmentTypeRepository assessmentTypeRepository;
    private final TeamRepository teamRepository;
    private final UserRepository userRepository;
    private final StorageService storageService;
    private final InlineImageService inlineImageService;
    private final VulnerabilityRepository vulnerabilityRepository;
    private final AssessmentChecklistRepository assessmentChecklistRepository;
    private final AssessmentSurveyRequestRepository assessmentSurveyRequestRepository;
    private final ChecklistTemplateRepository checklistTemplateRepository;
    private final NotebookService notebookService;
    private final NotificationService notificationService;
    private final VulnerabilityEventService vulnerabilityEventService;
    private final ApplicationIdConfigService applicationIdConfigService;
    private final ApplicationService applicationService;
    private final CampaignRepository campaignRepository;
    private final com.faction.clientportal.service.extension.ExtensionEventService extensionEventService;
    private final com.faction.clientportal.service.email.EventNotificationEmailSender eventEmailSender;
    private final DefaultReportTemplateService defaultReportTemplateService;
    private final SlaService slaService;
    private final WorkflowCatalogService workflowCatalogService;
    private final AssessmentWorkflowMoveService workflowMoveService;
    private final UnavailabilitySource unavailabilitySource;
    private final ApplicationSurveyService applicationSurveyService;
    private final ObjectProvider<ApplicationLockCheck> applicationLockCheck;

    /**
     * Create a new assessment from a report template.
     * Snapshots the template's field definitions at creation time.
     */
    public AssessmentDto createAssessment(CreateAssessmentRequest request, String userId) {
        WorkflowCatalog catalog = workflowCatalogService.load();
        Assessment saved = persistNewAssessment(request, userId, catalog);
        announceNewAssessment(saved, true);
        return migrateAndConvertToDto(saved, catalog);
    }

    /**
     * Everything a new assessment is made of — the row, its field-image references, the
     * "Assessment scheduled" chat post and its notebook root — and nothing that reaches outside
     * the database. The CSV import runs this for a whole batch in one transaction, so a failure
     * part-way leaves nothing behind, and only announces once the batch has committed.
     *
     * @param catalog the workflow catalog, loaded once by the caller — a batch shares one
     */
    public Assessment persistNewAssessment(CreateAssessmentRequest request, String userId, WorkflowCatalog catalog) {
        Application application;
        if (org.springframework.util.StringUtils.hasText(request.getApplicationId())) {
            application = applicationRepository.findById(request.getApplicationId())
                .orElseThrow(() -> new ResourceNotFoundException("Application not found with id: " + request.getApplicationId()));
        } else if (org.springframework.util.StringUtils.hasText(request.getAppId())) {
            application = applicationRepository.findByAppId(request.getAppId()).orElse(null);
            if (application == null) {
                String appName = org.springframework.util.StringUtils.hasText(request.getApplicationName())
                    ? request.getApplicationName()
                    : request.getName();
                application = createApplicationFromAssessment(request.getAppId(), appName, userId);
            }
        } else {
            if (org.springframework.util.StringUtils.hasText(request.getName())) {
                String appName = org.springframework.util.StringUtils.hasText(request.getApplicationName())
                    ? request.getApplicationName()
                    : request.getName();
                application = createApplicationFromAssessment(null, appName, userId);
            } else {
                throw new IllegalArgumentException("Either applicationId or appId must be provided, or assessment name must be set for auto-creation");
            }
        }

        ApplicationLockCheck lockCheck =
                applicationLockCheck == null ? null : applicationLockCheck.getIfAvailable();
        if (lockCheck != null && lockCheck.isLocked(application.getId())) {
            throw new com.faction.clientportal.exception.ApplicationLockedException(
                    "This application is read-only, so new assessments cannot be created for it.");
        }

        // Verify assessment type exists, and resolve the workflow it takes at creation
        AssessmentType assessmentType = assessmentTypeRepository.findById(request.getAssessmentTypeId())
            .orElseThrow(() -> new ResourceNotFoundException("Assessment type not found with id: " + request.getAssessmentTypeId()));
        AssessmentWorkflow workflow = catalog.forType(assessmentType);

        ReportTemplate template;
        if (org.springframework.util.StringUtils.hasText(request.getReportTemplateId())) {
            // Get report template and verify it can still be used. Deleted is looked up
            // separately from inactive so the message names the real problem: "not active" on a
            // template that has actually been deleted sends people to a toggle that isn't there.
            template = reportTemplateRepository.findByIdAndDeletedAtIsNull(request.getReportTemplateId())
                .orElseThrow(() -> reportTemplateRepository.existsById(request.getReportTemplateId())
                    ? new IllegalArgumentException(
                        "Report template has been deleted and cannot be used for new assessments")
                    : new ResourceNotFoundException(
                        "Report template not found with id: " + request.getReportTemplateId()));

            if (!template.getActive()) {
                throw new IllegalArgumentException("Report template is not active: " + template.getName());
            }

            // Verify template's assessment type matches request
            if (!template.getAssessmentTypeId().equals(request.getAssessmentTypeId())) {
                throw new IllegalArgumentException(
                    "Report template assessment type does not match. Expected: " + request.getAssessmentTypeId() +
                    ", Template has: " + template.getAssessmentTypeId()
                );
            }
        } else {
            // No template chosen (the create form left it blank, or a scheduled successor's
            // predecessor template is gone): the type's default, installed if need be.
            template = defaultReportTemplateService.resolveForAssessmentType(request.getAssessmentTypeId());
        }

        // Snapshot template data — only ASSESSMENT-scoped fields
        List<UserDefinedField> fieldDefinitionsSnapshot = template.getUserDefinedFields().stream()
            .filter(f -> f.getFieldScope() == null || f.getFieldScope() == FieldScope.ASSESSMENT)
            .collect(Collectors.toList());

        // Validate initial field values if provided
        Map<String, String> fieldValues = new HashMap<>();
        if (request.getInitialFieldValues() != null && !request.getInitialFieldValues().isEmpty()) {
            fieldValues = validateFieldValues(request.getInitialFieldValues(), fieldDefinitionsSnapshot);
        }

        // Auto-populate stakeholders from application if not provided
        List<Stakeholder> stakeholders = new ArrayList<>();
        if (request.getStakeholders() != null && !request.getStakeholders().isEmpty()) {
            stakeholders = request.getStakeholders().stream()
                .map(StakeholderDto::toEntity)
                .collect(Collectors.toList());
        } else if (application.getStakeHolders() != null && !application.getStakeHolders().isEmpty()) {
            // Copy stakeholders from application (new instances so edits on one don't leak to the other)
            stakeholders = application.getStakeHolders().stream()
                .map(sh -> Stakeholder.builder()
                    .name(sh.getName())
                    .email(sh.getEmail())
                    .role(sh.getRole())
                    .build())
                .collect(Collectors.toList());
        }

        // Handle assessorIds - support both legacy assessorId and new assessorIds
        List<String> assessorIds = new ArrayList<>();
        if (request.getAssessorIds() != null && !request.getAssessorIds().isEmpty()) {
            assessorIds = new ArrayList<>(request.getAssessorIds());
        } else if (request.getAssessorId() != null) {
            assessorIds.add(request.getAssessorId());
        }

        // Convert EngagementUrlDto to EngagementUrl
        List<EngagementUrl> engagementUrls = request.getEngagementUrls() != null
            ? request.getEngagementUrls().stream()
                .map(EngagementUrlDto::toEntity)
                .collect(Collectors.toList())
            : new ArrayList<>();

        // Create assessment
        Assessment assessment = Assessment.builder()
            .name(request.getName())
            .applicationId(application.getId())
            .assessmentTypeId(request.getAssessmentTypeId())
            .organizationId(application.getOrganizationId())
            .campaignId(request.getCampaignId())
            .teamId(request.getTeamId())
            .reportTemplateId(template.getId())
            .reportTemplateVersion(template.getVersion())
            .templateName(template.getName())
            .templateCss(template.getCss())
            .templateFont(template.getFont())
            .templatePalette(template.getReportPalette() == null
                    ? null : template.getReportPalette().copy())
            .templateFileId(template.getTemplateFileId())
            .scoringType(template.getScoringType())
            .sections(template.getSections() != null ? new ArrayList<>(template.getSections()) : new ArrayList<>())
            .fieldDefinitions(fieldDefinitionsSnapshot)
            .fieldValues(fieldValues)
            .workflowId(workflow.getId())
            .status(workflow.getNewAssessmentStatus())
            .assessorId(request.getAssessorId()) // Legacy field
            .assessorIds(assessorIds)
            .engagementManagerId(request.getEngagementManagerId())
            .remediationManagerId(remediationManagerFor(application, request.getRemediationManagerId()))
            .assessmentDate(LocalDateTime.now())
            .startDate(request.getStartDate())
            .plannedEndDate(request.getPlannedEndDate())
            .scope(request.getScope())
            .engagementUrls(engagementUrls)
            .stakeholders(stakeholders)
            .createdBy(userId)
            .lastUpdatedBy(userId)
            .createdAt(LocalDateTime.now())
            .updatedAt(LocalDateTime.now())
            .build();

        Assessment savedAssessment = assessmentRepository.save(assessment);
        // Values carried forward from another assessment hold that assessment's screenshots, and an
        // inline image authorises against its owner. Copying needs this assessment's id, hence after
        // the save; the second save only happens when something was actually copied.
        Map<String, String> rehomed = rehomeFieldImages(fieldValues, savedAssessment.getId(), userId);
        if (!rehomed.equals(fieldValues)) {
            savedAssessment.setFieldValues(rehomed);
            assessmentRepository.save(savedAssessment);
            fieldValues = rehomed;
        }
        // Field values supplied at creation were never indexed — only updateAssessment did it —
        // so a screenshot in a field of an assessment nobody edited again was deleted by the GC
        // a day later. The id only exists after the save, which is why this is not up with the
        // validation.
        for (Map.Entry<String, String> entry : fieldValues.entrySet()) {
            inlineImageService.updateRefsForField(
                    savedAssessment.getId(), entry.getKey(), entry.getValue());
        }
        log.info("Created assessment: {} from template: {} (version: {})",
            savedAssessment.getName(), template.getName(), template.getVersion());

        // Announce the new assessment in the application's chat
        String scheduledMsg = "**Assessment scheduled**: \"" + savedAssessment.getName() + "\" by {actor}"
            + (savedAssessment.getStartDate() != null
                ? ", starting " + savedAssessment.getStartDate().toLocalDate()
                : "")
            + ".";
        applicationService.addSystemComment(savedAssessment.getApplicationId(), scheduledMsg, userId);

        // Auto-create a root notebook node for this assessment
        notebookService.createRootNodeForAssessment(
            savedAssessment.getApplicationId(),
            savedAssessment.getId(),
            savedAssessment.getName(),
            savedAssessment.getStartDate(),
            userId
        );

        return savedAssessment;
    }

    /**
     * The remediation manager of a new assessment comes from its application: the application's
     * remediation owner is copied on, whatever the request asked for. Only an application without
     * one uses the requested user — and adopts them, when they are internal, so the next assessment
     * scheduled for it picks them up without asking. Later changes on either side are independent.
     */
    private String remediationManagerFor(Application application, String requested) {
        if (org.springframework.util.StringUtils.hasText(application.getRemediationOwnerId())) {
            return application.getRemediationOwnerId();
        }
        if (!org.springframework.util.StringUtils.hasText(requested)) {
            return null;
        }
        userRepository.findById(requested)
            .filter(u -> u.getDeletedAt() == null && Boolean.TRUE.equals(u.getIsInternal()))
            .ifPresent(owner -> {
                application.setRemediationOwnerId(owner.getId());
                applicationRepository.save(application);
            });
        return requested;
    }

    /**
     * Tell people and extensions about a newly persisted assessment. {@code notify} covers the
     * in-app notifications and the stakeholder email; the extension event always fires, because
     * an integration mirroring assessments has to see every one, announced or not.
     */
    public void announceNewAssessment(Assessment assessment, boolean notify) {
        if (notify) {
            String assessmentLink = "/assessments/" + assessment.getId();
            notifyUsers(assessment.getAssessorIds(), assessment.getName(), assessmentLink, "ASSESSOR_ASSIGNED");
            notifyUserById(assessment.getEngagementManagerId(), assessment.getName(), assessmentLink, "ASSESSMENT_CREATED");
            notifyUserById(assessment.getRemediationManagerId(), assessment.getName(), assessmentLink, "ASSESSMENT_CREATED");

            // Stakeholders and the app owner hear about it through the admin-configured
            // routing table rather than the per-user notification preferences: they are
            // addresses on an application, not accounts with a preference of their own.
            emailAssessmentEvent(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_CREATED,
                    assessment, null);
        }
        extensionEventService.assessmentChanged(
                assessment.getId(), com.faction.extender.AssessmentManager.Operation.Create);
    }

    /**
     * Update an assessment
     */
    @org.springframework.transaction.annotation.Transactional
    public AssessmentDto updateAssessment(String id, UpdateAssessmentRequest request, String userId) {
        return updateAssessment(id, request, userId, null);
    }

    /**
     * As {@link #updateAssessment(String, UpdateAssessmentRequest, String)}, but enforcing the
     * caller's edit scope: holding an edit permission isn't enough, it has to cover <em>this</em>
     * assessment. Internal callers (peer review, schedulers) use the unauthenticated overload.
     */
    @org.springframework.transaction.annotation.Transactional
    public AssessmentDto updateAssessment(String id, UpdateAssessmentRequest request, String userId,
                                          Authentication authentication) {
        // Loaded once, up front, and reused for the rest of the method — including the
        // moveToTypeWorkflow validation/apply below — rather than each of them loading their own.
        WorkflowCatalog catalog = workflowCatalogService.load();
        String moveToWorkflowId = workflowToMoveTo(id, request, authentication, catalog);

        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new ResourceNotFoundException("Assessment not found with id: " + id));

        // Out-of-scope reads already 404; an out-of-scope write is an explicit denial.
        accessScopeService.checkAssessmentEditAccess(authentication, assessment);

        AssessmentWorkflow workflow = catalog.forAssessment(assessment);

        // Peer-review lock guard — block field edits while a review is in flight.
        // Status-only updates (from the peer review service itself) are permitted.
        if (request.getStatus() == null || request.getName() != null
                || request.getFieldValues() != null || request.getAssessorIds() != null
                || request.getEngagementManagerId() != null || request.getRemediationManagerId() != null
                || request.getStartDate() != null || request.getPlannedEndDate() != null
                || request.getScope() != null || request.getEngagementUrls() != null
                || request.getStakeholders() != null || request.getReportTemplateId() != null
                || request.getTeamId() != null) {
            com.faction.clientportal.model.AssessmentPeerReviewStatus prStatus = assessment.getPeerReviewStatus();
            if (prStatus == com.faction.clientportal.model.AssessmentPeerReviewStatus.IN_PEER_REVIEW
                    || prStatus == com.faction.clientportal.model.AssessmentPeerReviewStatus.NEEDS_ACCEPTANCE) {
                throw new BusinessRuleException("Assessment is locked for peer review");
            }
        }

        // Update name
        if (request.getName() != null) {
            assessment.setName(request.getName());
        }

        // Update assessment type. The report template is chosen per type, so a type change needs a
        // template of the new type. A caller that names one belonging to another type is rejected —
        // that is a mistake, not something to resolve away. A caller that names none at all (the
        // Edit info dialog, and the API) has the new type's own template resolved for it, exactly as
        // creation resolves one; otherwise changing type could only ever fail.
        // Blank counts as "named none": the edit form clears its template picker when the type
        // changes and still sends the empty field, which must resolve rather than 404.
        final String requestedTemplateId =
                request.getReportTemplateId() == null || request.getReportTemplateId().isBlank()
                        ? null : request.getReportTemplateId();

        String typeChangeTemplateId = null;
        if (request.getAssessmentTypeId() != null
                && !request.getAssessmentTypeId().equals(assessment.getAssessmentTypeId())) {
            assessmentTypeRepository.findById(request.getAssessmentTypeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                    "Assessment type not found with id: " + request.getAssessmentTypeId()));
            if (requestedTemplateId != null) {
                ReportTemplate template = reportTemplateRepository.findById(requestedTemplateId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                        "Report template not found with id: " + requestedTemplateId));
                if (!request.getAssessmentTypeId().equals(template.getAssessmentTypeId())) {
                    throw new IllegalArgumentException(
                        "Report template assessment type does not match. Expected: "
                            + request.getAssessmentTypeId() + ", Template has: " + template.getAssessmentTypeId());
                }
            } else {
                ReportTemplate current = assessment.getReportTemplateId() == null ? null
                        : reportTemplateRepository.findById(assessment.getReportTemplateId()).orElse(null);
                // Only a template belonging to the old type needs replacing. An assessment carrying
                // none, or one already of the new type, keeps what it has — as it always did.
                if (current != null && !request.getAssessmentTypeId().equals(current.getAssessmentTypeId())) {
                    try {
                        typeChangeTemplateId = defaultReportTemplateService
                                .resolveForAssessmentType(request.getAssessmentTypeId()).getId();
                    } catch (IllegalStateException e) {
                        // The new type has nothing to move to. That is fixed by uploading a template,
                        // not by retrying, so it answers 400 with the reason instead of 500.
                        throw new IllegalArgumentException(e.getMessage(), e);
                    }
                    // The values were snapshotted from the old type's template and mean nothing under
                    // the new one, so the assessment starts from the new template's fields.
                    assessment.setFieldValues(new HashMap<>());
                }
            }
            assessment.setAssessmentTypeId(request.getAssessmentTypeId());
        }

        // Update campaign (empty string clears the assignment)
        if (request.getCampaignId() != null) {
            assessment.setCampaignId(request.getCampaignId().isEmpty() ? null : request.getCampaignId());
        }

        // Update application
        String previousApplicationId = assessment.getApplicationId();
        boolean applicationChanged = request.getApplicationId() != null
                && !request.getApplicationId().equals(previousApplicationId);
        if (request.getApplicationId() != null
                && !request.getApplicationId().equals(assessment.getApplicationId())) {
            Application newApp = applicationRepository.findById(request.getApplicationId())
                .orElseThrow(() -> new ResourceNotFoundException("Application not found with id: " + request.getApplicationId()));
            assessment.setApplicationId(request.getApplicationId());
            if (newApp.getOrganizationId() != null) {
                assessment.setOrganizationId(newApp.getOrganizationId());
            }
        }

        // Update team
        if (request.getTeamId() != null) {
            assessment.setTeamId(request.getTeamId().isBlank() ? null : request.getTeamId());
        }

        // Update field values with validation
        if (request.getFieldValues() != null) {
            Map<String, String> validatedValues = rehomeFieldImages(validateFieldValues(
                request.getFieldValues(),
                assessment.getFieldDefinitions()
            ), id, userId);
            // Merge with existing values
            assessment.getFieldValues().putAll(validatedValues);
            // Update inline image reference index for each saved field.
            // Assessment fields are not a mention surface — the @ picker is limited to
            // application comments, vulnerability comments and assessment notes.
            for (Map.Entry<String, String> entry : validatedValues.entrySet()) {
                inlineImageService.updateRefsForField(id, entry.getKey(), entry.getValue());
            }
        }

        // Whether this update is the transition into a completed status. Extensions
        // distinguish Finalize from an ordinary Update — it is the point an
        // integration pushes findings out to an issue tracker — so the transition has
        // to be noticed here, while the previous status is still known.
        boolean finalizing = false;

        // Captured before any field is touched: the "assessment changed" email quotes the
        // status it moved away from, and by the time that email is built the entity has
        // already been mutated.
        String previousStatus = assessment.getStatus();
        LocalDateTime previousStartDate = assessment.getStartDate();
        LocalDateTime previousPlannedEndDate = assessment.getPlannedEndDate();

        // Update status
        if (request.getStatus() != null) {
            String oldStatus = previousStatus;

            // Reopening: a completed assessment can be returned to an open status only inside the
            // reopen window. Past that it is a historical record — its findings have been reported
            // and their SLA clocks are running — so correcting it becomes a deliberate act rather
            // than an edit anyone with assessment access can make.
            if (AssessmentWorkflows.isCompleted(workflow, oldStatus)
                    && !AssessmentWorkflows.isCompleted(workflow, request.getStatus())) {
                if (!withinReopenWindow(assessment, workflow)) {
                    throw new IllegalArgumentException(
                            "This assessment was completed more than " + REOPEN_WINDOW_DAYS
                                    + " days ago and can no longer be reopened");
                }
                // No longer completed: clear the stamp so a later completion starts a fresh window.
                assessment.setCompletedDate(null);
            }

            // Block finalization if any preventClosure checklists have unanswered questions
            if (AssessmentWorkflows.isCompleted(workflow, request.getStatus())
                    && !AssessmentWorkflows.isCompleted(workflow, oldStatus)) {
                List<com.faction.clientportal.model.AssessmentChecklist> checklists =
                        assessmentChecklistRepository.findByAssessmentId(assessment.getId());
                List<String> blocking = checklists.stream()
                        .filter(cl -> {
                            com.faction.clientportal.model.ChecklistTemplate tpl =
                                    checklistTemplateRepository.findById(cl.getTemplateId()).orElse(null);
                            return tpl != null && tpl.isPreventClosure();
                        })
                        .filter(cl -> cl.getResponses() != null &&
                                cl.getResponses().stream().anyMatch(r -> r.getResult() == null))
                        .map(cl -> cl.getTemplateName())
                        .collect(Collectors.toList());
                if (!blocking.isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "Cannot finalize: the following checklists have unanswered questions: " +
                            String.join(", ", blocking));
                }
            }

            String completedStatus = workflow.getCompletedStatus();
            assessment.setStatus(request.getStatus());

            // Set completion date when status changes to a completed state
            if (AssessmentWorkflows.isCompleted(workflow, request.getStatus())
                    && !AssessmentWorkflows.isCompleted(workflow, oldStatus)) {
                // An import of historical work supplies the real completion date; everything else
                // is being completed right now.
                assessment.setCompletedDate(request.getCompletedDate() != null
                        ? request.getCompletedDate() : LocalDateTime.now());
                finalizing = true;

                // Mark all unfinalized vulnerabilities as opened on this date
                LocalDateTime now = LocalDateTime.now();
                // The remediation manager picked when the assessment was scheduled becomes each
                // finding's remediation owner. Resolved once here — findings inherit it at the
                // moment they open, and it is reassignable per finding from then on.
                User remediationOwner = assessment.getRemediationManagerId() == null ? null
                        : userRepository.findById(assessment.getRemediationManagerId()).orElse(null);
                List<com.faction.clientportal.model.Vulnerability> vulns =
                        vulnerabilityRepository.findByAssessmentIdAndDeletedAtIsNull(assessment.getId());
                for (com.faction.clientportal.model.Vulnerability v : vulns) {
                    if (v.getOpenedAt() == null) {
                        v.setOpenedAt(now);
                        // Transition from None → Open when first opened
                        if (v.getStatus() == null || "None".equals(v.getStatus())) {
                            v.setStatus("Open");
                        }
                        // Only seed an unowned finding: a reopened assessment must not undo a
                        // reassignment someone made while it was closed.
                        if (remediationOwner != null && v.getRemediationOwnerId() == null) {
                            v.setRemediationOwnerId(remediationOwner.getId());
                            subscribeToThread(v, remediationOwner.getUsername());
                        }
                    }
                }
                slaService.refreshAll(vulns, workflow);
                vulnerabilityRepository.saveAll(vulns);

                // Announce completion in the application's chat
                applicationService.addSystemComment(assessment.getApplicationId(),
                    "**Assessment completed**: \"" + assessment.getName() + "\" was marked "
                        + request.getStatus() + " by {actor}.",
                    userId);
            }

            // Set assessment date when status first moves into an active state
            if (assessment.getAssessmentDate() == null && !request.getStatus().equals(oldStatus)) {
                assessment.setAssessmentDate(LocalDateTime.now());
            }
        }

        // Correcting the completion date of an assessment that is already completed. The date
        // drives the reopen window and the completed-work counts, so rewriting history is a
        // super-admin act — unlike the completion transition above, where any editor (notably
        // the Faction 1 importer) may supply the real date. A date sent for an assessment that is
        // not completed has no meaning and is ignored.
        if (request.getCompletedDate() != null && !finalizing
                && AssessmentWorkflows.isCompleted(workflow, assessment.getStatus())) {
            if (!isSuperAdmin(authentication)) {
                throw new AccessDeniedException("Only a super admin can change the completion date");
            }
            assessment.setCompletedDate(request.getCompletedDate());
        }

        // Update assessor (legacy)
        if (request.getAssessorId() != null) {
            assessment.setAssessorId(request.getAssessorId());
        }

        // Update assessorIds
        if (request.getAssessorIds() != null) {
            List<String> previous = assessment.getAssessorIds() != null ? assessment.getAssessorIds() : List.of();
            List<String> newlyAdded = request.getAssessorIds().stream()
                    .filter(aid -> !previous.contains(aid))
                    .collect(Collectors.toList());
            assessment.setAssessorIds(request.getAssessorIds());
            notifyUsers(newlyAdded, assessment.getName(), "/assessments/" + assessment.getId(), "ASSESSOR_ASSIGNED");
        }

        // Update engagement manager
        if (request.getEngagementManagerId() != null) {
            assessment.setEngagementManagerId(request.getEngagementManagerId());
        }

        // Update remediation manager
        if (request.getRemediationManagerId() != null) {
            assessment.setRemediationManagerId(request.getRemediationManagerId());
        }

        // Update dates
        if (request.getStartDate() != null) {
            assessment.setStartDate(request.getStartDate());
        }

        if (request.getPlannedEndDate() != null) {
            assessment.setPlannedEndDate(request.getPlannedEndDate());
        }

        // Update scope
        if (request.getScope() != null) {
            assessment.setScope(request.getScope());
        }

        // Update engagement URLs
        if (request.getEngagementUrls() != null) {
            List<EngagementUrl> engagementUrls = request.getEngagementUrls().stream()
                .map(EngagementUrlDto::toEntity)
                .collect(Collectors.toList());
            assessment.setEngagementUrls(engagementUrls);
        }

        // Update stakeholders
        if (request.getStakeholders() != null) {
            List<Stakeholder> stakeholders = request.getStakeholders().stream()
                .map(StakeholderDto::toEntity)
                .collect(Collectors.toList());
            assessment.setStakeholders(stakeholders);
        }

        // Switch report template: re-snapshot metadata and force a field-definition re-sync. Either
        // the caller named a template, or a type change above resolved the new type's own.
        String switchTemplateId = requestedTemplateId != null ? requestedTemplateId : typeChangeTemplateId;
        if (switchTemplateId != null && !switchTemplateId.equals(assessment.getReportTemplateId())) {
            final String resolvedTemplateId = switchTemplateId;
            ReportTemplate newTemplate = reportTemplateRepository
                    .findById(resolvedTemplateId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Report template not found: " + resolvedTemplateId));
            assessment.setReportTemplateId(newTemplate.getId());
            assessment.setTemplateName(newTemplate.getName());
            assessment.setTemplateCss(newTemplate.getCss());
            assessment.setTemplateFileId(newTemplate.getTemplateFileId());
            if (newTemplate.getScoringType() != null) {
                assessment.setScoringType(newTemplate.getScoringType());
            }
            assessment.setSections(newTemplate.getSections() != null
                    ? new ArrayList<>(newTemplate.getSections()) : new ArrayList<>());
            // Force version mismatch so syncFieldDefinitionsIfNeeded always re-syncs
            assessment.setReportTemplateVersion(-1);
            log.info("Assessment {} template switched to {} ({})",
                    assessment.getId(), newTemplate.getName(), newTemplate.getId());
        }

        assessment.setLastUpdatedBy(userId);
        assessment.setUpdatedAt(LocalDateTime.now());

        // Sync field definitions if template version changed (including the switch above)
        syncFieldDefinitionsIfNeeded(assessment);

        Assessment updatedAssessment = assessmentRepository.save(assessment);
        log.info("Updated assessment: {} (status: {})", updatedAssessment.getName(), updatedAssessment.getStatus());

        // Surveys follow the assessment to its new application (runs after the move is persisted).
        if (applicationChanged) {
            applicationSurveyService.onAssessmentApplicationChanged(updatedAssessment.getId(), userId);
        }

        if (moveToWorkflowId != null) {
            workflowMoveService.move(updatedAssessment.getId(), moveToWorkflowId, false, catalog);
            updatedAssessment = assessmentRepository.findById(updatedAssessment.getId()).orElseThrow();
        }

        extensionEventService.assessmentChanged(updatedAssessment.getId(),
            finalizing ? com.faction.extender.AssessmentManager.Operation.Finalize
                       : com.faction.extender.AssessmentManager.Operation.Update);

        // Completing an assessment is also a change, but only the completion email is
        // sent: two emails describing one save reads as a bug.
        if (finalizing) {
            emailAssessmentEvent(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_COMPLETED,
                    updatedAssessment, null);
        } else if (worthAnnouncing(updatedAssessment, previousStatus,
                previousStartDate, previousPlannedEndDate)) {
            emailAssessmentEvent(com.faction.clientportal.model.EmailNotificationEvent.ASSESSMENT_CHANGED,
                    updatedAssessment, previousStatus);
        }

        return migrateAndConvertToDto(updatedAssessment, catalog);
    }

    /**
     * The workflow this update moves the assessment onto, or null when it stays where it is.
     *
     * <p>Two ways in. Changing the assessment type carries the assessment onto that type's workflow:
     * the type decides the workflow everywhere else — a new assessment is created on its type's — so
     * leaving the two disagreeing is what produced assessments holding statuses their own workflow
     * does not define. Choosing the type is choosing its workflow, so this needs nothing beyond the
     * right to edit the assessment.
     *
     * <p>{@code moveToTypeWorkflow} is the other: an explicit move for an assessment already out of
     * step with its type, without changing the type. That is a configuration action and still needs
     * {@code config:write}.
     *
     * <p>Either way the move is validated (edition, archived target) before anything is saved, on
     * the one catalog the caller already loaded.
     */
    private String workflowToMoveTo(String id, UpdateAssessmentRequest request, Authentication authentication,
                                    WorkflowCatalog catalog) {
        Assessment current = assessmentRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found with id: " + id));

        boolean typeChanged = request.getAssessmentTypeId() != null
                && !request.getAssessmentTypeId().equals(current.getAssessmentTypeId());
        if (!typeChanged && !Boolean.TRUE.equals(request.getMoveToTypeWorkflow())) {
            return null;
        }
        if (!typeChanged
                && !hasAuthority(authentication, Permission.CONFIG_WRITE.getPermission())
                && !hasAuthority(authentication, RequiresPermissionAuthorizationManager.SUPER_ADMIN)) {
            throw new AccessDeniedException("Moving an assessment to another workflow needs config:write");
        }

        String typeId = request.getAssessmentTypeId() != null ? request.getAssessmentTypeId() : current.getAssessmentTypeId();
        String workflowId = typeId == null ? AssessmentWorkflow.DEFAULT_ID
                : assessmentTypeRepository.findById(typeId).map(AssessmentType::getWorkflowId).orElse(AssessmentWorkflow.DEFAULT_ID);
        if (workflowId.equals(current.getWorkflowId())) {
            return null;
        }
        // Validation only — no finding/completion work — so this doesn't pay for a full dry-run move.
        workflowMoveService.checkMove(current, workflowId, catalog);
        return workflowId;
    }

    /**
     * Get an assessment by ID
     */
    public AssessmentDto getAssessment(String id) {
        return getAssessment(id, null);
    }

    public AssessmentDto getAssessment(String id, Authentication authentication) {
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new ResourceNotFoundException("Assessment not found with id: " + id));

        // Out of scope reads as "not found" rather than 403, so ids in other orgs / other
        // pentesters' assessments can't be probed. Same tiers the list query applies.
        if (!accessScopeService.resolveAssessmentScope(authentication).permits(assessment)) {
            throw new ResourceNotFoundException("Assessment not found with id: " + id);
        }

        syncFieldDefinitionsIfNeeded(assessment);
        WorkflowCatalog catalog = workflowCatalogService.load();
        applyDateTransitionIfNeeded(assessment, catalog.forAssessment(assessment));
        AssessmentDto dto = migrateAndConvertToDto(assessment, catalog);
        applySurveyStatus(List.of(dto));
        return dto;
    }

    /**
     * Sync the assessment's snapshotted field definitions with the live template.
     * Uses variableName as the stable key so that existing fieldValues (keyed by snapshot ID)
     * remain valid after the sync. Runs only when the template version has advanced.
     */
    private void syncFieldDefinitionsIfNeeded(Assessment assessment) {
        if (assessment.getReportTemplateId() == null) return;
        ReportTemplate template = reportTemplateRepository
            .findById(assessment.getReportTemplateId()).orElse(null);
        if (template == null) return;

        boolean dirty = false;

        // ── Always sync sections (no version gate) ───────────────────────────
        List<String> templateSections = template.getSections() != null
            ? template.getSections() : new ArrayList<>();
        List<String> assessmentSections = assessment.getSections() != null
            ? assessment.getSections() : new ArrayList<>();
        if (!templateSections.equals(assessmentSections)) {
            assessment.setSections(new ArrayList<>(templateSections));
            dirty = true;
            log.info("Synced sections for assessment {} from template", assessment.getId());
        }

        // ── Always sync the template DOCX file + CSS (no version gate) ───────
        // Assessments created before a DOCX was uploaded to the template snapshot
        // a null templateFileId; report generation needs the live template's file.
        if (template.getTemplateFileId() != null
                && !template.getTemplateFileId().equals(assessment.getTemplateFileId())) {
            assessment.setTemplateFileId(template.getTemplateFileId());
            dirty = true;
            log.info("Synced template file for assessment {} from template", assessment.getId());
        }
        if (template.getCss() != null && !template.getCss().equals(assessment.getTemplateCss())) {
            assessment.setTemplateCss(template.getCss());
            dirty = true;
        }
        if (template.getFont() != null && !template.getFont().equals(assessment.getTemplateFont())) {
            assessment.setTemplateFont(template.getFont());
            dirty = true;
        }

        // ── Sync field definitions only when template version advanced ───────
        Integer templateVersion = template.getVersion() != null ? template.getVersion() : 1;
        Integer assessmentVersion = assessment.getReportTemplateVersion() != null
            ? assessment.getReportTemplateVersion() : 0;

        if (!templateVersion.equals(assessmentVersion)) {
            // Build lookup of existing snapshot fields by variableName → snapshot ID
            List<UserDefinedField> snapshot = assessment.getFieldDefinitions() != null
                ? assessment.getFieldDefinitions() : new ArrayList<>();
            Map<String, String> varNameToSnapshotId = new HashMap<>();
            for (UserDefinedField f : snapshot) {
                varNameToSnapshotId.put(f.getVariableName(), f.getId());
            }

            // Only ASSESSMENT-scoped fields belong in an assessment snapshot.
            // null fieldScope is treated as ASSESSMENT for backwards compatibility with
            // records that existed before the fieldScope feature was introduced.
            // Sort by displayOrder so the assessment always reflects the template's field order.
            List<UserDefinedField> assessmentFields = template.getUserDefinedFields().stream()
                .filter(f -> f.getFieldScope() == null || f.getFieldScope() == FieldScope.ASSESSMENT)
                .sorted(Comparator.comparingInt(f -> f.getDisplayOrder() != null ? f.getDisplayOrder() : 0))
                .collect(Collectors.toList());

            // Merge: for each ASSESSMENT-scoped template field, keep snapshot ID if it existed, otherwise use template ID
            List<UserDefinedField> merged = new ArrayList<>();
            for (UserDefinedField tf : assessmentFields) {
                UserDefinedField copy = deepCopyField(tf);
                String existingId = varNameToSnapshotId.get(tf.getVariableName());
                if (existingId != null) {
                    copy.setId(existingId); // preserve so fieldValues keys remain valid
                }
                merged.add(copy);
            }

            // Remove fieldValues whose field IDs are no longer in merged
            Set<String> validIds = merged.stream().map(UserDefinedField::getId).collect(Collectors.toSet());
            if (assessment.getFieldValues() != null) {
                assessment.getFieldValues().entrySet().removeIf(e -> !validIds.contains(e.getKey()));
            }

            assessment.setFieldDefinitions(merged);
            assessment.setReportTemplateVersion(templateVersion);
            dirty = true;
            log.info("Synced field definitions for assessment {} to template version {}",
                assessment.getId(), templateVersion);
        }

        if (dirty) {
            assessmentRepository.save(assessment);
        }
    }

    /**
     * Automatically transitions the assessment status to inProgressStatus when today
     * falls within the [startDate, plannedEndDate] window and the assessment is still
     * in the newAssessmentStatus. This prevents overriding statuses that have been
     * manually advanced past the initial state.
     */
    private void applyDateTransitionIfNeeded(Assessment assessment, AssessmentWorkflow workflow) {
        if (assessment.getStartDate() == null || assessment.getPlannedEndDate() == null) return;
        if (AssessmentWorkflows.isCompleted(workflow, assessment.getStatus())) return;

        var config = workflow;
        String newStatus = config.getNewAssessmentStatus();
        String inProgressStatus = config.getInProgressStatus();

        LocalDateTime now = LocalDateTime.now();
        boolean inWindow = !now.isBefore(assessment.getStartDate()) && !now.isAfter(assessment.getPlannedEndDate());
        if (inWindow && newStatus.equals(assessment.getStatus())) {
            assessment.setStatus(inProgressStatus);
            assessment.setUpdatedAt(LocalDateTime.now());
            assessmentRepository.save(assessment);
            log.info("Auto-transitioned assessment {} to {} (date window active)",
                    assessment.getId(), inProgressStatus);
        }
    }

    private UserDefinedField deepCopyField(UserDefinedField src) {
        UserDefinedField copy = new UserDefinedField();
        copy.setId(src.getId());
        copy.setVariableName(src.getVariableName());
        copy.setDisplayName(src.getDisplayName());
        copy.setFieldType(src.getFieldType());
        copy.setRequired(src.getRequired());
        copy.setHelpText(src.getHelpText());
        copy.setMinLength(src.getMinLength());
        copy.setMaxLength(src.getMaxLength());
        copy.setDropdownOptions(src.getDropdownOptions() != null
            ? new ArrayList<>(src.getDropdownOptions()) : null);
        copy.setDefaultValue(src.getDefaultValue());
        copy.setDisplayOrder(src.getDisplayOrder());
        copy.setFieldScope(src.getFieldScope());
        copy.setShowInScheduling(src.getShowInScheduling());
        return copy;
    }

    /**
     * Search assessments with pagination
     */
    public Page<AssessmentDto> searchAssessments(
        String applicationId,
        String organizationId,
        String assessmentTypeId,
        String assessorId,
        String status,
        String name,
        Pageable pageable,
        Authentication authentication
    ) {
        if (isOrgScopedUser(authentication)) {
            // Membership scope is a union of organizations and sub-organization applications, which
            // the single-column finders below cannot express — route through the scoped search.
            return searchAssessmentsAdvanced(name, applicationId, null, organizationId, assessmentTypeId, null,
                    assessorId, status, null, null, null, null, null, null, null, null, null, Boolean.TRUE, null,
                    null, null, null, null, null, pageable, authentication);
        }
        return searchAssessments(applicationId, organizationId, assessmentTypeId, assessorId, status, name, pageable);
    }

    public Page<AssessmentDto> searchAssessments(
        String applicationId,
        String organizationId,
        String assessmentTypeId,
        String assessorId,
        String status,
        String name,
        Pageable pageable
    ) {
        Page<Assessment> assessments;

        if (applicationId != null && assessmentTypeId != null) {
            assessments = assessmentRepository.findByApplicationIdAndAssessmentTypeIdAndDeletedAtIsNull(
                applicationId, assessmentTypeId, pageable
            );
        } else if (applicationId != null) {
            assessments = assessmentRepository.findByApplicationIdAndDeletedAtIsNull(applicationId, pageable);
        } else if (organizationId != null) {
            assessments = assessmentRepository.findByOrganizationIdAndDeletedAtIsNull(organizationId, pageable);
        } else if (assessorId != null) {
            assessments = assessmentRepository.findByAssessorIdAndDeletedAtIsNull(assessorId, pageable);
        } else if (status != null) {
            assessments = assessmentRepository.findByStatusAndDeletedAtIsNull(status, pageable);
        } else if (name != null && !name.isEmpty()) {
            assessments = assessmentRepository.searchByName(name, pageable);
        } else {
            assessments = assessmentRepository.findAll(pageable);
        }

        WorkflowCatalog catalog = workflowCatalogService.load();
        return assessments.map(a -> migrateAndConvertToDto(a, catalog));
    }

    /**
     * Advanced search with multiple filters
     */
    public Page<AssessmentDto> searchAssessmentsAdvanced(
        String search,
        String applicationId,
        Collection<String> applicationIds,
        String organizationId,
        String assessmentTypeId,
        String assessorId,
        String status,
        LocalDateTime startDateFrom,
        LocalDateTime startDateTo,
        LocalDateTime endDateFrom,
        LocalDateTime endDateTo,
        Boolean pastDue,
        Boolean showCompleted,
        Boolean assignedToMe,
        String currentUserId,
        Pageable pageable,
        Authentication authentication
    ) {
        return searchAssessmentsAdvanced(search, applicationId, applicationIds, organizationId, assessmentTypeId, null, assessorId,
            status, null, null, startDateFrom, startDateTo, endDateFrom, endDateTo, null, null, pastDue, showCompleted, null,
            assignedToMe, currentUserId, null, null, null, pageable, authentication);
    }

    /**
     * Advanced search with multiple filters, including the manager-dashboard-only
     * dimensions: team (any assessor belongs to the team), campaign, and vulnerability
     * severity (assessment has at least one opened vulnerability of a selected severity).
     */
    public Page<AssessmentDto> searchAssessmentsAdvanced(
        String search,
        String applicationId,
        Collection<String> applicationIds,
        String organizationId,
        String assessmentTypeId,
        Collection<String> assessmentTypeIds,
        String assessorId,
        String status,
        Collection<String> statuses,
        Boolean openSurveysOnly,
        LocalDateTime startDateFrom,
        LocalDateTime startDateTo,
        LocalDateTime endDateFrom,
        LocalDateTime endDateTo,
        LocalDateTime completedDateFrom,
        LocalDateTime completedDateTo,
        Boolean pastDue,
        Boolean showCompleted,
        Boolean onlyCompleted,
        Boolean assignedToMe,
        String currentUserId,
        String teamId,
        String campaignId,
        List<VulnerabilitySeverity> severities,
        Pageable pageable,
        Authentication authentication
    ) {
        return searchAssessmentsAdvanced(search, applicationId, applicationIds, organizationId,
                assessmentTypeId, assessmentTypeIds, assessorId, status, statuses, openSurveysOnly, null,
                startDateFrom, startDateTo, endDateFrom, endDateTo, completedDateFrom, completedDateTo,
                null, null, pastDue, showCompleted, onlyCompleted, assignedToMe, currentUserId,
                teamId, campaignId, severities, pageable, authentication);
    }

    /**
     * As above, plus the survey status filter ("waiting" | "confirmed", case-insensitive) the
     * Scheduling page's survey pills send.
     */
    public Page<AssessmentDto> searchAssessmentsAdvanced(
        String search,
        String applicationId,
        Collection<String> applicationIds,
        String organizationId,
        String assessmentTypeId,
        Collection<String> assessmentTypeIds,
        String assessorId,
        String status,
        Collection<String> statuses,
        Boolean openSurveysOnly,
        String surveyStatus,
        LocalDateTime startDateFrom,
        LocalDateTime startDateTo,
        LocalDateTime endDateFrom,
        LocalDateTime endDateTo,
        LocalDateTime completedDateFrom,
        LocalDateTime completedDateTo,
        Boolean pastDue,
        Boolean showCompleted,
        Boolean onlyCompleted,
        Boolean assignedToMe,
        String currentUserId,
        String teamId,
        String campaignId,
        List<VulnerabilitySeverity> severities,
        Pageable pageable,
        Authentication authentication
    ) {
        return searchAssessmentsAdvanced(search, applicationId, applicationIds, organizationId,
                assessmentTypeId, assessmentTypeIds, assessorId, status, statuses, openSurveysOnly, surveyStatus,
                startDateFrom, startDateTo, endDateFrom, endDateTo, completedDateFrom, completedDateTo,
                null, null, pastDue, showCompleted, onlyCompleted, assignedToMe, currentUserId,
                teamId, campaignId, severities, pageable, authentication);
    }

    /**
     * As above, plus the activity window: one date range matched against an assessment's start,
     * planned end, or completed date (see {@link AssessmentSearchCriteria#activityFrom()}). The
     * operational dashboard filters this way, because most assessments carry no start date and a
     * start-date-only window hid the finished work its stats-cards were counting.
     */
    public Page<AssessmentDto> searchAssessmentsAdvanced(
        String search,
        String applicationId,
        Collection<String> applicationIds,
        String organizationId,
        String assessmentTypeId,
        Collection<String> assessmentTypeIds,
        String assessorId,
        String status,
        Collection<String> statuses,
        Boolean openSurveysOnly,
        LocalDateTime startDateFrom,
        LocalDateTime startDateTo,
        LocalDateTime endDateFrom,
        LocalDateTime endDateTo,
        LocalDateTime completedDateFrom,
        LocalDateTime completedDateTo,
        LocalDateTime activityFrom,
        LocalDateTime activityTo,
        Boolean pastDue,
        Boolean showCompleted,
        Boolean onlyCompleted,
        Boolean assignedToMe,
        String currentUserId,
        String teamId,
        String campaignId,
        List<VulnerabilitySeverity> severities,
        Pageable pageable,
        Authentication authentication
    ) {
        return searchAssessmentsAdvanced(search, applicationId, applicationIds, organizationId,
                assessmentTypeId, assessmentTypeIds, assessorId, status, statuses, openSurveysOnly, null,
                startDateFrom, startDateTo, endDateFrom, endDateTo, completedDateFrom, completedDateTo,
                activityFrom, activityTo, pastDue, showCompleted, onlyCompleted, assignedToMe, currentUserId,
                teamId, campaignId, severities, pageable, authentication);
    }

    /** The full search: every filter above, plus the survey status filter. */
    public Page<AssessmentDto> searchAssessmentsAdvanced(
        String search,
        String applicationId,
        Collection<String> applicationIds,
        String organizationId,
        String assessmentTypeId,
        Collection<String> assessmentTypeIds,
        String assessorId,
        String status,
        Collection<String> statuses,
        Boolean openSurveysOnly,
        String surveyStatus,
        LocalDateTime startDateFrom,
        LocalDateTime startDateTo,
        LocalDateTime endDateFrom,
        LocalDateTime endDateTo,
        LocalDateTime completedDateFrom,
        LocalDateTime completedDateTo,
        LocalDateTime activityFrom,
        LocalDateTime activityTo,
        Boolean pastDue,
        Boolean showCompleted,
        Boolean onlyCompleted,
        Boolean assignedToMe,
        String currentUserId,
        String teamId,
        String campaignId,
        List<VulnerabilitySeverity> severities,
        Pageable pageable,
        Authentication authentication
    ) {
        // Force-scope the result set to what the caller may read. The tiers are resolved centrally
        // (AccessScopeService#resolveAssessmentScope) and applied here as mandatory query filters —
        // an org-scoped caller can never query another org, and a team- or assigned-scoped pentester
        // only ever sees their team's / their own assessments regardless of the filters they pass.
        var scope = accessScopeService.resolveAssessmentScope(authentication);
        if (scope.denied()) {
            return Page.empty(pageable);
        }
        java.util.Set<String> ownedAppIds = null;
        java.util.Set<String> scopeOrgIds = null;
        java.util.Set<String> scopeAppIds = null;
        java.util.Set<String> scopeTeamIds = null;
        String scopeAssessorId = null;
        switch (scope.kind()) {
            case ORG -> { scopeOrgIds = scope.orgIds(); scopeAppIds = scope.appIds(); }
            case OWNED -> ownedAppIds = scope.appIds();
            case TEAM -> scopeTeamIds = scope.teamIds();
            case ASSIGNED -> scopeAssessorId = scope.assessorId();
            default -> { /* unrestricted — the caller's own filters stand */ }
        }

        final java.util.Set<String> effectiveOwnedAppIds = ownedAppIds;
        final java.util.Set<String> effectiveScopeOrgIds = scopeOrgIds;
        final java.util.Set<String> effectiveScopeAppIds = scopeAppIds;
        final java.util.Set<String> effectiveScopeTeamIds = scopeTeamIds;
        final String effectiveScopeAssessorId = scopeAssessorId;
        final String effectiveOrgId = organizationId;
        final String effectiveAppId = applicationId;

        // Resolve team membership once, before the stream (avoids a per-assessment lookup)
        final java.util.Set<String> teamMemberIds = teamId != null
            ? userRepository.findByTeamIdsContaining(teamId).stream()
                .map(User::getId)
                .collect(Collectors.toSet())
            : null;

        log.info("Advanced search - Filters: search={}, appId={}, orgId={}, typeId={}, assessorId={}, status={}, " +
                "pastDue={}, showCompleted={}, assignedToMe={}, currentUserId={}",
                search, effectiveAppId, effectiveOrgId, assessmentTypeId, assessorId, status,
                pastDue, showCompleted, assignedToMe, currentUserId);

        // One catalog snapshot serves the completed filter and the DTO conversion below.
        WorkflowCatalog catalog = workflowCatalogService.load();
        var severityOrdinals = (severities == null || severities.isEmpty())
                ? null
                : severities.stream().map(Enum::ordinal).toList();

        // Statuses are user-configured strings, so compare case-insensitively like the single-status
        // filter does; the repository expects them already lower-cased.
        var statusFilter = (statuses == null || statuses.isEmpty()) ? null
                : statuses.stream().filter(st -> st != null && !st.isBlank())
                        .map(st -> st.trim().toLowerCase()).distinct().toList();
        // "Open surveys" lives in another table, so resolve it to assessment ids the query can
        // intersect with. An empty result means nothing matches — not "no filter".
        var openSurveyIds = resolveSurveyRestriction(openSurveysOnly, surveyStatus);

        var criteria = AssessmentSearchCriteria.builder()
                .search(search)
                .applicationId(effectiveAppId)
                .applicationIds(applicationIds)
                .organizationId(effectiveOrgId)
                .ownedAppIds(effectiveOwnedAppIds)
                .scopeOrgIds(effectiveScopeOrgIds)
                .scopeAppIds(effectiveScopeAppIds)
                .assessmentTypeId(assessmentTypeId)
                .assessmentTypeIds(assessmentTypeIds)
                .assessorId(assessorId)
                .status(status)
                .statuses(statusFilter)
                .restrictAssessmentIds(openSurveyIds)
                .startDateFrom(startDateFrom)
                .startDateTo(startDateTo)
                .endDateFrom(endDateFrom)
                .endDateTo(endDateTo)
                .completedDateFrom(completedDateFrom)
                .completedDateTo(completedDateTo)
                .activityFrom(activityFrom)
                .activityTo(activityTo)
                .pastDue(Boolean.TRUE.equals(pastDue))
                // "Survey waiting" means work still to chase, so it never lists finished
                // assessments — the same rule the Past Due pill follows.
                .excludeCompleted((Boolean.FALSE.equals(showCompleted) && !Boolean.TRUE.equals(onlyCompleted))
                        || isSurveyWaitingFilter(surveyStatus))
                .onlyCompleted(Boolean.TRUE.equals(onlyCompleted))
                .assignedToMe(Boolean.TRUE.equals(assignedToMe))
                .currentUserId(currentUserId)
                .teamMemberIds(teamMemberIds)
                .scopeAssessorId(effectiveScopeAssessorId)
                .scopeTeamIds(effectiveScopeTeamIds)
                .campaignId(campaignId)
                .severityOrdinals(severityOrdinals)
                .completed(catalog.completedStatusFilter())
                .now(LocalDateTime.now())
                .build();

        Page<Assessment> page = assessmentRepository.searchAdvanced(criteria, pageable);

        List<AssessmentDto> dtos = page.getContent().stream()
                .map(a -> migrateAndConvertToDto(a, catalog))
                .collect(Collectors.toList());
        applySurveyStatus(dtos);

        return new PageImpl<>(dtos, pageable, page.getTotalElements());
    }

    /**
     * Resolves the survey filters to the assessment ids the search may return, or null for no
     * restriction. {@code openSurveys=true} and {@code surveyStatus=waiting} are the same set;
     * given both filters, the sets intersect. An empty set means nothing matches.
     */
    private java.util.Set<String> resolveSurveyRestriction(Boolean openSurveysOnly, String surveyStatus) {
        java.util.Set<String> ids = null;
        if (Boolean.TRUE.equals(openSurveysOnly)) {
            ids = new java.util.HashSet<>(assessmentSurveyRequestRepository.findAssessmentIdsWithOpenRequests());
        }
        if (surveyStatus != null && !surveyStatus.isBlank()) {
            List<String> byStatus = switch (surveyStatus.trim().toLowerCase()) {
                case "waiting" -> assessmentSurveyRequestRepository.findAssessmentIdsWithOpenRequests();
                case "confirmed" -> assessmentSurveyRequestRepository.findAssessmentIdsWithAllRequestsConfirmed();
                default -> throw new IllegalArgumentException(
                        "Invalid surveyStatus '" + surveyStatus + "': expected 'waiting' or 'confirmed'");
            };
            if (ids == null) {
                ids = new java.util.HashSet<>(byStatus);
            } else {
                ids.retainAll(byStatus);
            }
        }
        return ids;
    }

    private static boolean isSurveyWaitingFilter(String surveyStatus) {
        return surveyStatus != null && "waiting".equalsIgnoreCase(surveyStatus.trim());
    }

    /** Fills each DTO's survey status and counts with one grouped query for the whole list. */
    private void applySurveyStatus(List<AssessmentDto> dtos) {
        if (dtos.isEmpty()) return;
        List<String> ids = dtos.stream().map(AssessmentDto::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return;
        Map<String, AssessmentSurveyRequestRepository.SurveyRequestCounts> counts =
                assessmentSurveyRequestRepository.countByAssessmentIds(ids).stream()
                        .collect(Collectors.toMap(
                                AssessmentSurveyRequestRepository.SurveyRequestCounts::getAssessmentId, c -> c));
        for (AssessmentDto dto : dtos) {
            var c = counts.get(dto.getId());
            if (c == null || c.getTotal() == 0) {
                dto.setSurveyStatus(null);
                dto.setSurveyRequestCount(0);
                dto.setSurveyWaitingCount(0);
            } else {
                dto.setSurveyRequestCount((int) c.getTotal());
                dto.setSurveyWaitingCount((int) c.getWaiting());
                dto.setSurveyStatus(c.getWaiting() > 0 ? "WAITING" : "CONFIRMED");
            }
        }
    }

    /**
     * How long a completed assessment stays reopenable. The assessment list no longer keeps a
     * completed assessment visible for this window — "show completed" is the way to reach it.
     */
    public static final int REOPEN_WINDOW_DAYS = 30;

    /**
     * Whether a completed assessment is still inside its reopen window. A completed assessment with
     * no {@code completedDate} predates that stamp being recorded; it is treated as outside the
     * window rather than reopenable forever.
     */
    public boolean withinReopenWindow(Assessment assessment) {
        return withinReopenWindow(assessment, workflowCatalogService.forAssessment(assessment));
    }

    /**
     * As {@link #withinReopenWindow(Assessment)}, but taking the assessment's workflow when the
     * caller already has it, avoiding a repeat catalog load.
     */
    private boolean withinReopenWindow(Assessment assessment, AssessmentWorkflow workflow) {
        if (!AssessmentWorkflows.isCompleted(workflow, assessment.getStatus())) {
            return false;
        }
        LocalDateTime completed = assessment.getCompletedDate();
        return completed != null && completed.isAfter(LocalDateTime.now().minusDays(REOPEN_WINDOW_DAYS));
    }

    /** Row-level scope applied to the assessment summary aggregate. */
    private enum SummaryScope { ORG, OWNED, UNSCOPED }

    /**
     * Aggregate assessment counts for the nav badge / dashboards, scoped like the list endpoint.
     * Uses a single {@code GROUP BY workflow_id, status} query — the badge only needs totals, so it must not
     * route through searchAssessmentsAdvanced (which materializes every row and calls getConfig()
     * per row).
     */
    public AssessmentSummaryDto assessmentSummary(Authentication authentication) {
        // The badge must count exactly the rows the list would show, so it reads the same
        // resolved scope rather than re-deriving one (they used to disagree: team/assigned
        // callers fell through to the global count).
        var scope = accessScopeService.resolveAssessmentScope(authentication);

        List<Object[]> rows = switch (scope.kind()) {
            case DENIED -> List.of();
            // Fail closed everywhere below: a scope that resolves to nothing counts nothing
            // rather than falling back to global totals.
            case ORG -> membershipStatusCounts(scope);
            case OWNED -> scope.appIds() == null || scope.appIds().isEmpty()
                    ? List.of() : assessmentRepository.countByWorkflowAndStatusGroupedOwned(scope.appIds());
            case TEAM -> scope.teamIds() == null || scope.teamIds().isEmpty()
                    ? List.of() : assessmentRepository.countByWorkflowAndStatusGroupedTeam(scope.teamIds());
            case ASSIGNED -> scope.assessorId() == null
                    ? List.of() : assessmentRepository.countByWorkflowAndStatusGroupedAssigned(scope.assessorId());
            case UNRESTRICTED -> assessmentRepository.countByWorkflowAndStatusGroupedAll();
        };

        WorkflowCatalog catalog = workflowCatalogService.load();
        long total = rows.stream().mapToLong(row -> ((Number) row[3]).longValue()).sum();
        // Completed means the row's own workflow's completed status (an unknown workflow id uses Default
        // Workflow's); a null status is active. Note this deliberately excludes assessments still inside
        // their reopen window: they remain in the queue so they can be reopened, but they are finished
        // work, and the badge counts what still needs doing. The badge is therefore lower than the
        // unfiltered list length.
        Predicate<Object[]> isActive =
                row -> !AssessmentWorkflows.isCompleted(catalog.forId((String) row[0]), (String) row[1]);
        long active = rows.stream()
                .filter(isActive)
                .mapToLong(row -> ((Number) row[3]).longValue())
                .sum();

        // The same rows broken down by type, for the sidebar's per-type badges: one more grouping
        // column rather than a query per type. Every type present in the rows gets an entry, so a
        // type whose assessments are all finished reports zero instead of going missing.
        Map<String, Long> activeByType = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String typeId = (String) row[2];
            if (typeId == null) continue; // an assessment with no type belongs to no menu entry
            activeByType.merge(typeId, isActive.test(row) ? ((Number) row[3]).longValue() : 0L, Long::sum);
        }

        return AssessmentSummaryDto.builder()
                .active(active).total(total).activeByType(activeByType).build();
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(authority));
    }


    /**
     * The users who may be added as assessors on this assessment: the members of the assessment's
     * team, or — when the assessment has no team set — every internal user.
     *
     * <p>Exists so the assessment edit dialog doesn't have to read the whole user directory:
     * {@code /users} requires {@code users:read}, which the Pentester role deliberately lacks, so
     * assessors editing their own assessment had no way to see who they could add. Read access to
     * the assessment is the gate here, which is also what makes the team restriction enforceable
     * server-side rather than by client-side filtering.
     */
    public List<AssignableUserDto> getAssignableAssessors(String assessmentId, Authentication authentication) {
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
            .orElseThrow(() -> new ResourceNotFoundException("Assessment not found with id: " + assessmentId));
        accessScopeService.checkAssessmentAccess(authentication, assessment);

        List<User> candidates = assessment.getTeamId() != null
                ? userRepository.findByTeamIdsContaining(assessment.getTeamId())
                : userRepository.findAll();

        return candidates.stream()
                .filter(u -> Boolean.TRUE.equals(u.getIsInternal()))
                .filter(u -> u.getDeletedAt() == null && u.getDisabledAt() == null)
                .map(AssignableUserDto::fromEntity)
                .sorted(Comparator.comparing(AssignableUserDto::displayName,
                        Comparator.nullsLast(String::compareToIgnoreCase)))
                .toList();
    }

    /**
     * Get assessments by application
     */
    public Page<AssessmentDto> getAssessmentsByApplication(String applicationId, Pageable pageable) {
        return getAssessmentsByApplication(applicationId, pageable, null);
    }

    public Page<AssessmentDto> getAssessmentsByApplication(String applicationId, Pageable pageable, Authentication authentication) {
        Application app = applicationRepository.findById(applicationId)
            .orElseThrow(() -> new ResourceNotFoundException("Application not found with id: " + applicationId));

        accessScopeService.checkApplicationAccess(authentication, app);

        // Application access alone isn't enough: within an application a caller still only sees the
        // assessments their read scope allows, so this routes through the scoped search rather than
        // querying the application's assessments directly.
        var scope = accessScopeService.resolveAssessmentScope(authentication);
        if (scope.denied()) {
            return Page.empty(pageable);
        }
        WorkflowCatalog catalog = workflowCatalogService.load();
        if (scope.unrestricted()) {
            return assessmentRepository.findByApplicationIdAndDeletedAtIsNull(applicationId, pageable)
                    .map(a -> migrateAndConvertToDto(a, catalog));
        }
        var criteria = AssessmentSearchCriteria.builder()
                .applicationId(applicationId)
                .scopeOrgIds(scope.kind() == AccessScopeService.AssessmentScopeKind.ORG ? scope.orgIds() : null)
                .scopeAppIds(scope.kind() == AccessScopeService.AssessmentScopeKind.ORG ? scope.appIds() : null)
                .ownedAppIds(scope.kind() == AccessScopeService.AssessmentScopeKind.OWNED ? scope.appIds() : null)
                .scopeTeamIds(scope.kind() == AccessScopeService.AssessmentScopeKind.TEAM ? scope.teamIds() : null)
                .scopeAssessorId(scope.kind() == AccessScopeService.AssessmentScopeKind.ASSIGNED ? scope.assessorId() : null)
                .now(LocalDateTime.now())
                .build();
        Page<Assessment> page = assessmentRepository.searchAdvanced(criteria, pageable);
        return new PageImpl<>(page.getContent().stream().map(a -> migrateAndConvertToDto(a, catalog)).toList(),
                pageable, page.getTotalElements());
    }

    /**
     * Delete an assessment (soft delete)
     */
    @org.springframework.transaction.annotation.Transactional
    public void deleteAssessment(String id, String userId) {
        deleteAssessment(id, userId, null);
    }

    /**
     * Soft-deletes an assessment, enforcing the caller's delete scope: {@code :delete:all} reaches
     * every assessment, {@code :delete:team} only their teams'. The endpoint gate accepts both, so
     * without this check the team tier would delete anything — the gate alone cannot tell them
     * apart. A null authentication is an internal caller and is unscoped.
     */
    @org.springframework.transaction.annotation.Transactional
    public void deleteAssessment(String id, String userId, Authentication authentication) {
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(id)
            .orElseThrow(() -> new ResourceNotFoundException("Assessment not found with id: " + id));
        accessScopeService.checkAssessmentDeleteAccess(authentication, assessment);

        // Snapshot for extensions before the soft delete hides the row.
        extensionEventService.assessmentDeleting(id);

        assessment.setDeletedAt(LocalDateTime.now());
        assessment.setLastUpdatedBy(userId);
        assessment.setUpdatedAt(LocalDateTime.now());

        assessmentRepository.save(assessment);
        inlineImageService.deleteRefsForAssessment(id);
        applicationSurveyService.onAssessmentDeleted(id);
        log.info("Soft deleted assessment: {}", assessment.getName());
    }

    /**
     * Validate field values against field definitions
     */
    public Map<String, String> validateFieldValues(
        Map<String, String> fieldValues,
        List<UserDefinedField> fieldDefinitions
    ) {
        if (fieldValues == null || fieldValues.isEmpty()) {
            return new HashMap<>();
        }

        // Create a map of field definitions for quick lookup
        Map<String, UserDefinedField> fieldDefMap = new HashMap<>();
        for (UserDefinedField field : fieldDefinitions) {
            fieldDefMap.put(field.getId(), field);
        }

        Map<String, String> validatedValues = new HashMap<>();

        for (Map.Entry<String, String> entry : fieldValues.entrySet()) {
            String fieldId = entry.getKey();
            String value = entry.getValue();

            // Check if field exists
            UserDefinedField fieldDef = fieldDefMap.get(fieldId);
            if (fieldDef == null) {
                throw new IllegalArgumentException("Unknown field ID: " + fieldId);
            }

            // Validate based on field type and constraints
            validateFieldValue(fieldDef, value);

            validatedValues.put(fieldId, value);
        }

        return validatedValues;
    }

    /**
     * Points every image in the values at a copy this assessment owns, so variables carried forward
     * from another assessment render for this one's readers. Images it already owns are untouched.
     */
    private Map<String, String> rehomeFieldImages(Map<String, String> values, String assessmentId,
                                                  String userId) {
        Map<String, String> seen = new HashMap<>();
        Map<String, String> rehomed = new HashMap<>();
        values.forEach((fieldId, value) -> rehomed.put(fieldId, InlineImageService.rehomeImages(value, seen,
                imageId -> inlineImageService.materializeInto(imageId, assessmentId, userId))));
        return rehomed;
    }

    /**
     * Validate a single field value
     */
    private void validateFieldValue(UserDefinedField fieldDef, String value) {
        // Check required
        if (Boolean.TRUE.equals(fieldDef.getRequired()) && (value == null || value.trim().isEmpty())) {
            throw new IllegalArgumentException("Field '" + fieldDef.getDisplayName() + "' is required");
        }

        // Skip further validation if value is null or empty
        if (value == null || value.trim().isEmpty()) {
            return;
        }

        // Validate length for STRING and RICH_TEXT types
        if (fieldDef.getFieldType() == FieldType.STRING || fieldDef.getFieldType() == FieldType.RICH_TEXT) {
            if (fieldDef.getMinLength() != null && value.length() < fieldDef.getMinLength()) {
                throw new IllegalArgumentException(
                    "Field '" + fieldDef.getDisplayName() + "' must be at least " +
                    fieldDef.getMinLength() + " characters long"
                );
            }
            if (fieldDef.getMaxLength() != null && value.length() > fieldDef.getMaxLength()) {
                throw new IllegalArgumentException(
                    "Field '" + fieldDef.getDisplayName() + "' must not exceed " +
                    fieldDef.getMaxLength() + " characters"
                );
            }
        }

        // Validate DROPDOWN values
        if (fieldDef.getFieldType() == FieldType.DROPDOWN) {
            if (fieldDef.getDropdownOptions() != null &&
                !fieldDef.getDropdownOptions().isEmpty() &&
                !fieldDef.getDropdownOptions().contains(value)) {
                throw new IllegalArgumentException(
                    "Field '" + fieldDef.getDisplayName() + "' has invalid value. " +
                    "Must be one of: " + fieldDef.getDropdownOptions()
                );
            }
        }
    }

    /**
     * Get assessment metrics/statistics
     */
    public AssessmentMetricsDto getMetrics(String organizationId, List<String> assessmentTypeIds,
                                           Authentication authentication) {
        java.util.function.Predicate<Assessment> ofTypes = ofTypes(assessmentTypeIds);
        if (isOrgScopedUser(authentication)) {
            var scope = accessScopeService.resolveAssessmentScope(authentication);
            final String requested = organizationId;
            return getMetrics(a -> scope.permits(a)
                    && (requested == null || requested.equals(a.getOrganizationId()))
                    && ofTypes.test(a));
        }
        return getMetrics(a -> (organizationId == null || organizationId.equals(a.getOrganizationId()))
                && ofTypes.test(a));
    }

    /**
     * Narrows metrics to assessments of the given types, so the Scheduling pills count only what the
     * calendar and list beneath them show. No types counts every type, as before. Blank ids are
     * ignored: a stray empty value would otherwise match nothing and zero every pill.
     */
    private static java.util.function.Predicate<Assessment> ofTypes(List<String> assessmentTypeIds) {
        Set<String> ids = assessmentTypeIds == null ? Set.of() : assessmentTypeIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return a -> true;
        return a -> ids.contains(a.getAssessmentTypeId());
    }

    public AssessmentMetricsDto getMetrics(String organizationId) {
        return getMetrics(a -> organizationId == null || organizationId.equals(a.getOrganizationId()));
    }

    private AssessmentMetricsDto getMetrics(java.util.function.Predicate<Assessment> rowFilter) {
        // Load all non-deleted assessments the caller may count
        List<Assessment> all = assessmentRepository.findAll().stream()
            .filter(a -> a.getDeletedAt() == null)
            .filter(rowFilter)
            .collect(Collectors.toList());

        long totalCount = all.size();

        // Build per-status count map
        Map<String, Long> statusCounts = all.stream()
            .filter(a -> a.getStatus() != null)
            .collect(Collectors.groupingBy(Assessment::getStatus, Collectors.counting()));

        // Past due: past planned end date and not in its own workflow's completed status
        WorkflowCatalog catalog = workflowCatalogService.load();
        List<Assessment> pastDueAssessments = assessmentRepository.findPastDue(LocalDateTime.now());
        long pastDueCount = pastDueAssessments.stream()
            .filter(a -> a.getDeletedAt() == null)
            .filter(rowFilter)
            .filter(a -> !AssessmentWorkflows.isCompleted(catalog.forAssessment(a), a.getStatus()))
            .count();

        // Survey pills: the same rows, split by their survey requests (one grouped query).
        // A completed assessment is never "waiting" — like Past Due, the pill only counts work
        // still in progress.
        Map<String, Assessment> rowsById = all.stream()
            .collect(Collectors.toMap(Assessment::getId, a -> a, (a, b) -> a));
        long surveyWaitingCount = 0;
        long surveyConfirmedCount = 0;
        for (var c : assessmentSurveyRequestRepository.countAllByAssessment()) {
            Assessment row = rowsById.get(c.getAssessmentId());
            if (c.getTotal() == 0 || row == null) continue;
            if (c.getWaiting() > 0) {
                if (!AssessmentWorkflows.isCompleted(catalog.forAssessment(row), row.getStatus())) {
                    surveyWaitingCount++;
                }
            } else {
                surveyConfirmedCount++;
            }
        }

        return AssessmentMetricsDto.builder()
            .totalCount(totalCount)
            .pastDueCount(pastDueCount)
            .statusCounts(statusCounts)
            .surveyWaitingCount(surveyWaitingCount)
            .surveyConfirmedCount(surveyConfirmedCount)
            .build();
    }

    /**
     * Daily vulnerability trend (counts per severity per day) for a given lifecycle
     * event type, backed by the TimescaleDB continuous aggregate. Org-scoped users are
     * restricted to their own organization.
     */
    public List<VulnerabilityTrendPointDto> getVulnerabilityTrend(
        String organizationId, String eventType, int days, Authentication authentication) {
        if (isOrgScopedUser(authentication)) {
            // The trend aggregate is per organization. A caller in several organizations, or with
            // sub-organization grants only, is narrowed to their first organization (or a requested
            // one they belong to) rather than shown a union the aggregate cannot produce.
            var access = accessScopeService.resolveOrgAccess(authentication);
            java.util.Set<String> visible = accessScopeService.visibleOrganizationIds(access);
            if (organizationId == null || !visible.contains(organizationId)) {
                organizationId = visible.stream().sorted().findFirst().orElse(null);
            }
            if (organizationId == null) {
                return List.of();
            }
        }
        String type = (eventType == null || eventType.isBlank())
            ? VulnerabilityEventService.CREATED : eventType;
        return vulnerabilityEventService.dailySeverityTrend(organizationId, type, days);
    }

    /**
     * Get assessments by date range (for calendar view)
     */
    public Page<AssessmentDto> getAssessmentsByDateRange(
        LocalDateTime startDate,
        LocalDateTime endDate,
        Pageable pageable
    ) {
        return getAssessmentsByDateRange(startDate, endDate, pageable, null);
    }

    public Page<AssessmentDto> getAssessmentsByDateRange(
        LocalDateTime startDate,
        LocalDateTime endDate,
        Pageable pageable,
        Authentication authentication
    ) {
        WorkflowCatalog catalog = workflowCatalogService.load();
        if (isOrgScopedUser(authentication)) {
            final var scope = accessScopeService.resolveAssessmentScope(authentication);
            Page<Assessment> assessments = assessmentRepository.findByDateRange(startDate, endDate, pageable);
            List<Assessment> filtered = assessments.getContent().stream()
                    .filter(scope::permits)
                    .collect(Collectors.toList());
            List<AssessmentDto> dtos = filtered.stream()
                    .map(a -> migrateAndConvertToDto(a, catalog)).collect(Collectors.toList());
            applySurveyStatus(dtos);
            return new PageImpl<>(dtos, pageable, filtered.size());
        }
        Page<Assessment> assessments = assessmentRepository.findByDateRange(startDate, endDate, pageable);
        List<AssessmentDto> dtos = assessments.getContent().stream()
                .map(a -> migrateAndConvertToDto(a, catalog)).collect(Collectors.toList());
        applySurveyStatus(dtos);
        return new PageImpl<>(dtos, pageable, assessments.getTotalElements());
    }

    /**
     * Detect conflicting assessments
     */
    public List<AssessmentDto> detectConflicts(
        String assessmentId,
        List<String> assessorIds,
        LocalDateTime startDate,
        LocalDateTime endDate
    ) {
        if (assessorIds == null || assessorIds.isEmpty() || startDate == null || endDate == null) {
            return Collections.emptyList();
        }

        try {
            String assessorIdsJson = objectMapper.writeValueAsString(assessorIds);
            List<Assessment> conflicts = assessmentRepository.findConflictingByAssessors(
                assessorIdsJson, startDate, endDate
            );

            // Exclude the current assessment from conflicts
            if (assessmentId != null) {
                conflicts = conflicts.stream()
                    .filter(a -> !a.getId().equals(assessmentId))
                    .collect(Collectors.toList());
            }

            WorkflowCatalog catalog = workflowCatalogService.load();
            return conflicts.stream()
                .map(a -> migrateAndConvertToDto(a, catalog))
                .collect(Collectors.toList());
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize assessor IDs", e);
            return Collections.emptyList();
        }
    }

    /**
     * Report, for each candidate assessor, whether they are already booked across a proposed
     * window — the question a scheduler asks before choosing, rather than after.
     *
     * <p>One query for everyone rather than one per user: the overlap predicate is the same
     * for all of them, so the work is in finding the assessments in the window, not in
     * attributing them. Assessors are then matched in memory against the candidate list.
     *
     * @param assessmentId the assessment being scheduled, excluded from its own conflicts;
     *                     null when creating
     * @param assessorIds  the candidates to report on
     * @param startDate    start of the proposed window
     * @param endDate      planned end of the proposed window
     * @return one entry per candidate, in the order asked, free ones included
     */
    public List<AssessorAvailabilityDto> getAssessorAvailability(
        String assessmentId,
        List<String> assessorIds,
        LocalDateTime startDate,
        LocalDateTime endDate
    ) {
        if (assessorIds == null || assessorIds.isEmpty() || startDate == null || endDate == null) {
            return Collections.emptyList();
        }

        List<Assessment> overlapping;
        try {
            String assessorIdsJson = objectMapper.writeValueAsString(assessorIds);
            overlapping = assessmentRepository.findConflictingByAssessors(
                assessorIdsJson, startDate, endDate
            );
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize assessor IDs", e);
            return Collections.emptyList();
        }

        Map<String, List<AssessorAvailabilityDto.ConflictingAssessment>> byAssessor = new HashMap<>();
        for (Assessment a : overlapping) {
            // An assessment never conflicts with itself, or the assessors already on it all
            // read as busy the moment someone edits its dates.
            if (assessmentId != null && assessmentId.equals(a.getId())) continue;
            if (a.getAssessorIds() == null) continue;

            AssessorAvailabilityDto.ConflictingAssessment clash =
                AssessorAvailabilityDto.ConflictingAssessment.builder()
                    .id(a.getId())
                    .name(a.getName())
                    .startDate(a.getStartDate())
                    .plannedEndDate(a.getPlannedEndDate())
                    .build();

            // The query matches an assessment if ANY of its assessors was asked about, so its
            // other assessors are in this list too and must not be attributed to this request.
            for (String assessorId : a.getAssessorIds()) {
                if (assessorIds.contains(assessorId)) {
                    byAssessor.computeIfAbsent(assessorId, k -> new ArrayList<>()).add(clash);
                }
            }
        }

        Map<String, List<UnavailabilityDto>> unavailableByUser = unavailabilitySource
            .find(assessorIds, startDate.toLocalDate(), endDate.toLocalDate())
            .stream()
            .collect(Collectors.groupingBy(UnavailabilityDto::userId));

        return assessorIds.stream()
            .map(userId -> {
                List<AssessorAvailabilityDto.ConflictingAssessment> clashes =
                    byAssessor.getOrDefault(userId, Collections.emptyList());
                List<UnavailabilityDto> unavailable =
                    unavailableByUser.getOrDefault(userId, Collections.emptyList());
                return AssessorAvailabilityDto.builder()
                    .userId(userId)
                    .busy(!clashes.isEmpty() || !unavailable.isEmpty())
                    .conflicts(clashes)
                    .unavailable(unavailable)
                    .build();
            })
            .collect(Collectors.toList());
    }

    /**
     * Export assessments to CSV
     */
    public String exportToCsv(List<AssessmentDto> assessments) {
        StringBuilder csv = new StringBuilder();

        // Header
        csv.append("ID,Name,Status,Application ID,Assessment Type ID,Organization ID,")
           .append("Engagement Manager,Remediation Manager,Assessors,")
           .append("Start Date,Planned End Date,Completed Date,")
           .append("Created At,Created By\n");

        // Data rows
        for (AssessmentDto assessment : assessments) {
            csv.append(escapeCSV(assessment.getId())).append(",");
            csv.append(escapeCSV(assessment.getName())).append(",");
            csv.append(escapeCSV(assessment.getStatus() != null ? assessment.getStatus().toString() : "")).append(",");
            csv.append(escapeCSV(assessment.getApplicationId())).append(",");
            csv.append(escapeCSV(assessment.getAssessmentTypeId())).append(",");
            csv.append(escapeCSV(assessment.getOrganizationId())).append(",");
            csv.append(escapeCSV(assessment.getEngagementManagerId())).append(",");
            csv.append(escapeCSV(assessment.getRemediationManagerId())).append(",");
            csv.append(escapeCSV(
                assessment.getAssessorIds() != null ? String.join(";", assessment.getAssessorIds()) : ""
            )).append(",");
            csv.append(escapeCSV(
                assessment.getStartDate() != null ? assessment.getStartDate().toString() : ""
            )).append(",");
            csv.append(escapeCSV(
                assessment.getPlannedEndDate() != null ? assessment.getPlannedEndDate().toString() : ""
            )).append(",");
            csv.append(escapeCSV(
                assessment.getCompletedDate() != null ? assessment.getCompletedDate().toString() : ""
            )).append(",");
            csv.append(escapeCSV(
                assessment.getCreatedAt() != null ? assessment.getCreatedAt().toString() : ""
            )).append(",");
            csv.append(escapeCSV(assessment.getCreatedBy())).append("\n");
        }

        return csv.toString();
    }

    /**
     * Escape CSV values
     */
    private String escapeCSV(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    /**
     * Migrate assessorId to assessorIds if needed and convert to DTO
     */
    private AssessmentDto migrateAndConvertToDto(Assessment assessment, WorkflowCatalog catalog) {
        migrateAssessorId(assessment);
        AssessmentDto dto = AssessmentDto.fromEntity(assessment);
        enrichWithDisplayNames(dto);
        dto.setVulnerabilitySummary(computeVulnerabilitySummary(assessment));
        AssessmentWorkflow workflow = catalog.forAssessment(assessment);
        dto.setCompleted(AssessmentWorkflows.isCompleted(workflow, assessment.getStatus()));
        // Compute isPastDue using the assessment's own workflow (status-aware)
        dto.setIsPastDue(assessment.getPlannedEndDate() != null
                && LocalDateTime.now().isAfter(assessment.getPlannedEndDate())
                && !AssessmentWorkflows.isCompleted(workflow, assessment.getStatus()));
        return dto;
    }

    // All findings count, opened or not — the summary reflects what's been found so far
    private AssessmentDto.VulnerabilitySummary computeVulnerabilitySummary(Assessment assessment) {
        String assessmentId = assessment.getId();
        boolean hasSections = assessment.getSections() != null && !assessment.getSections().isEmpty();
        return AssessmentDto.VulnerabilitySummary.builder()
            .unsectioned(hasSections ? vulnerabilityRepository.countUnsectioned(assessmentId, assessment.getSections()) : 0L)
            .critical(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.CRITICAL))
            .high(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.HIGH))
            .medium(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.MEDIUM))
            .low(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.LOW))
            .informational(vulnerabilityRepository.countByAssessmentIdAndSeverityAndDeletedAtIsNull(assessmentId, VulnerabilitySeverity.INFORMATIONAL))
            .build();
    }

    /**
     * Enrich DTO with display names for related entities
     */
    private void enrichWithDisplayNames(AssessmentDto dto) {
        // Get application name and human-readable appId
        if (dto.getApplicationId() != null) {
            applicationRepository.findById(dto.getApplicationId())
                .ifPresent(app -> {
                    dto.setApplicationName(app.getName());
                    dto.setAppId(app.getAppId());
                });
        }

        // Get assessment type name
        if (dto.getAssessmentTypeId() != null) {
            assessmentTypeRepository.findById(dto.getAssessmentTypeId())
                .ifPresent(type -> dto.setAssessmentTypeName(type.getName()));
        }

        // Get campaign name
        if (dto.getCampaignId() != null) {
            campaignRepository.findById(dto.getCampaignId())
                .ifPresent(campaign -> dto.setCampaignName(campaign.getName()));
        }
        // Get team name
        if (dto.getTeamId() != null) {
            teamRepository.findById(dto.getTeamId())
                .ifPresent(team -> dto.setTeamName(team.getName()));
        }

        // Get assessor names and emails
        List<String> assessorNames = new ArrayList<>();
        List<String> assessorEmails = new ArrayList<>();
        if (dto.getAssessorIds() != null && !dto.getAssessorIds().isEmpty()) {
            for (String assessorId : dto.getAssessorIds()) {
                userRepository.findById(assessorId).ifPresent(user -> {
                    String displayName = user.getFirstName() != null && user.getLastName() != null
                        ? user.getFirstName() + " " + user.getLastName()
                        : user.getUsername();
                    assessorNames.add(displayName);
                    if (user.getEmail() != null) {
                        assessorEmails.add(user.getEmail());
                    }
                });
            }
        }
        dto.setAssessorNames(assessorNames);
        dto.setAssessorEmails(assessorEmails);

        // Get engagement manager name
        if (dto.getEngagementManagerId() != null) {
            userRepository.findById(dto.getEngagementManagerId()).ifPresent(user -> {
                String displayName = user.getFirstName() != null && user.getLastName() != null
                    ? user.getFirstName() + " " + user.getLastName()
                    : user.getUsername();
                dto.setEngagementManagerName(displayName);
                if (user.getEmail() != null) {
                    dto.setEngagementManagerEmail(user.getEmail());
                }
            });
        }

        log.debug("Enriched assessment {}: application={}, type={}, team={}, assessors={}",
            dto.getId(), dto.getApplicationName(), dto.getAssessmentTypeName(),
            dto.getTeamName(), dto.getAssessorNames());
    }

    private Application createApplicationFromAssessment(String appId, String appName, String userId) {
        Application application = Application.builder()
                .appId(appId)
                .name(appName)
                .status(ApplicationStatus.PRODUCTION)
                .region("Global")
                .createdBy(userId)
                .lastUpdatedBy(userId)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        if (org.springframework.util.StringUtils.isEmpty(application.getAppId()) && applicationIdConfigService.isEnabled()) {
            application.setAppId(applicationIdConfigService.generateNextAppId());
        }

        return applicationRepository.save(application);
    }

    /** The nav badge's ORG-scope counts, matching the list's membership predicate exactly. */
    private List<Object[]> membershipStatusCounts(AccessScopeService.AssessmentScope scope) {
        var orgs = scope.orgIds() == null ? java.util.Set.<String>of() : scope.orgIds();
        var apps = scope.appIds() == null ? java.util.Set.<String>of() : scope.appIds();
        if (orgs.isEmpty() && apps.isEmpty()) return List.of();
        if (apps.isEmpty()) return assessmentRepository.countByWorkflowAndStatusGroupedOrgs(orgs);
        if (orgs.isEmpty()) return assessmentRepository.countByWorkflowAndStatusGroupedOwned(apps);
        return assessmentRepository.countByWorkflowAndStatusGroupedMembership(orgs, apps);
    }

    private static boolean isSuperAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(RequiresPermissionAuthorizationManager.SUPER_ADMIN));
    }

    private boolean isOrgScopedUser(Authentication authentication) {
        if (authentication == null) return false;
        boolean isSuperAdmin = isSuperAdmin(authentication);
        boolean hasReadAll = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(Permission.ASSESSMENTS_READ_ALL.getPermission()));
        boolean hasReadOrg = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().endsWith(":org"));
        return !isSuperAdmin && !hasReadAll && hasReadOrg;
    }

    /**
     * Migrate legacy assessorId to assessorIds array
     */
    private void migrateAssessorId(Assessment assessment) {
        if (assessment.getAssessorId() != null &&
            (assessment.getAssessorIds() == null || assessment.getAssessorIds().isEmpty())) {
            assessment.setAssessorIds(Collections.singletonList(assessment.getAssessorId()));
        }
    }

    // ── File attachment methods ──────────────────────────────────────────────

    /**
     * Allocate a file id and the backend URL the client streams the body to.
     *
     * <p>The two-phase shape (allocate → upload → confirm) is unchanged; what
     * changed is that the upload URL points at this application rather than at
     * object storage, so the bytes arrive over an authenticated request and
     * storage stays unreachable from the browser.
     */
    public UploadTargetResponse prepareUpload(
            String assessmentId, String fileName, String userId) {
        assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));

        String fileId = UUID.randomUUID().toString();
        String key = storageService.buildKey(assessmentId, fileId, fileName);

        log.info("Prepared upload for assessment {} file {} by user {}", assessmentId, fileName, userId);
        return UploadTargetResponse.builder()
                .fileId(fileId)
                .uploadUrl(String.format("/api/v1/assessments/%s/files/%s/content", assessmentId, fileId))
                .storageKey(key)
                .build();
    }

    /** Stream an uploaded body straight into storage under the allocated key. */
    public void storeUpload(String assessmentId, String fileId, String fileName,
                            String contentType, long contentLength, InputStream body) {
        assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));
        String key = storageService.buildKey(assessmentId, fileId, fileName);
        storageService.uploadStream(key, body, contentLength, contentType);
    }

    /**
     * Confirm a completed upload by persisting the file metadata to the assessment.
     */
    public AssessmentFileDto confirmFileUpload(
            String assessmentId, String fileId, String fileName,
            String contentType, Long fileSize, String userId) {
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));

        String displayName = userRepository.findById(userId).map(u -> {
            String n = ((u.getFirstName() != null ? u.getFirstName() : "") + " " +
                    (u.getLastName() != null ? u.getLastName() : "")).trim();
            return n.isEmpty() ? u.getUsername() : n;
        }).orElse(userId);

        String key = storageService.buildKey(assessmentId, fileId, fileName);
        AssessmentFile file = AssessmentFile.builder()
                .id(fileId)
                .fileName(fileName)
                .contentType(contentType)
                .fileSize(fileSize)
                .storageKey(key)
                .uploadedBy(userId)
                .uploadedByName(displayName)
                .uploadedAt(LocalDateTime.now())
                .build();

        if (assessment.getAttachments() == null) {
            assessment.setAttachments(new ArrayList<>());
        }
        assessment.getAttachments().add(file);
        assessmentRepository.save(assessment);

        log.info("Confirmed upload of file {} ({}) to assessment {}", fileName, fileId, assessmentId);
        return AssessmentFileDto.fromEntity(file);
    }

    /**
     * Open an attachment's bytes for streaming to the client. The caller owns the
     * returned stream and must close it.
     */
    public StorageService.StoredFile openFile(String assessmentId, String fileId) {
        return openFile(assessmentId, fileId, null);
    }

    /**
     * An engagement's attachments — scoping documents, raw tool output, screenshots.
     *
     * <p>The scope check is the tenant boundary: the permissions on this endpoint include the
     * external {@code :org} and {@code :owned} reads, and the path is on the media-cookie
     * allowlist, so without it a plain link with a foreign id served another customer's evidence.
     * ReportController has done this correctly all along; this path did not.
     */
    public StorageService.StoredFile openFile(
            String assessmentId, String fileId, Authentication authentication) {
        accessScopeService.checkAssessmentAccess(authentication, assessmentId);
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));

        AssessmentFile file = assessment.getAttachments().stream()
                .filter(f -> fileId.equals(f.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("File not found: " + fileId));

        return new StorageService.StoredFile(
                storageService.openStream(file.getStorageKey()), file.getFileName());
    }

    /**
     * Delete a file from storage and remove its metadata from the assessment.
     */
    public void deleteFile(String assessmentId, String fileId, String userId) {
        Assessment assessment = assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));

        AssessmentFile file = assessment.getAttachments().stream()
                .filter(f -> fileId.equals(f.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("File not found: " + fileId));

        storageService.deleteObject(file.getStorageKey());
        assessment.getAttachments().removeIf(f -> fileId.equals(f.getId()));
        assessmentRepository.save(assessment);

        log.info("Deleted file {} from assessment {} by user {}", fileId, assessmentId, userId);
    }

    // ── Notification helpers ───────────────────────────────────────────────────

    /**
     * Puts a username on a finding's discussion, so the remediation owner hears about comments
     * by default. Mirrors {@code VulnerabilityService.addSubscribers} — the caller saves.
     */
    private void subscribeToThread(com.faction.clientportal.model.Vulnerability vuln, String username) {
        if (username == null || username.isBlank()) return;
        if (vuln.getSubscribers() == null) vuln.setSubscribers(new ArrayList<>());
        if (!vuln.getSubscribers().contains(username)) vuln.getSubscribers().add(username);
    }

    /** Notify a list of users (IDs) that they've been assigned to an assessment. */
    private void notifyUsers(List<String> userIds, String assessmentName, String link, String type) {
        if (userIds == null || userIds.isEmpty()) return;
        for (String userId : userIds) {
            notifyUserById(userId, assessmentName, link, type);
        }
    }

    /**
     * Mails the audiences an admin has switched on for this assessment event.
     *
     * <p>Fire-and-forget: {@code EventNotificationEmailSender.send} is {@code @Async} and
     * swallows its own failures, so nothing here can fail the save that triggered it.
     *
     * @param previousStatus the status the assessment moved away from, quoted in the
     *                       "changed" email; null when it is not a status change.
     */
    private void emailAssessmentEvent(com.faction.clientportal.model.EmailNotificationEvent event,
                                      Assessment assessment, String previousStatus) {
        try {
            String link = "/assessments/" + assessment.getId();
            List<String> lines = new ArrayList<>();
            List<String[]> details = new ArrayList<>();

            switch (event) {
                case ASSESSMENT_CREATED -> lines.add("A new assessment has been scheduled: "
                        + assessment.getName() + ".");
                case ASSESSMENT_COMPLETED -> lines.add("The assessment \"" + assessment.getName()
                        + "\" has been completed.");
                default -> lines.add("The assessment \"" + assessment.getName()
                        + "\" has been updated.");
            }

            details.add(new String[]{"Assessment", assessment.getName()});
            details.add(new String[]{"Status", assessment.getStatus()});
            if (previousStatus != null && !previousStatus.equals(assessment.getStatus())) {
                details.add(new String[]{"Previous status", previousStatus});
            }
            if (assessment.getStartDate() != null) {
                details.add(new String[]{"Start date", assessment.getStartDate().toLocalDate().toString()});
            }
            if (assessment.getPlannedEndDate() != null) {
                details.add(new String[]{"Planned end date",
                        assessment.getPlannedEndDate().toLocalDate().toString()});
            }
            if (assessment.getCompletedDate() != null) {
                details.add(new String[]{"Completed", assessment.getCompletedDate().toLocalDate().toString()});
            }

            eventEmailSender.send(com.faction.clientportal.service.email.EventNotificationEmailSender.Event.builder()
                    .key(event.key())
                    .event(event)
                    .assessment(assessment)
                    .subject(subjectFor(event, assessment))
                    .title(event.label())
                    .lines(lines)
                    .details(details)
                    .ctaLabel("View the assessment")
                    .ctaLink(link)
                    .build());
        } catch (Exception e) {
            log.warn("Could not queue the {} email for assessment {}: {}",
                    event, assessment.getId(), e.getMessage());
        }
    }

    /**
     * Whether this save is worth an "assessment changed" email: the status moved, or a date the
     * reader plans around did.
     *
     * <p>Every other edit is silent. The assessment screen saves as you type, so anything else
     * meant a stakeholder list got a mail per keystroke's worth of autosave — for a custom field, a
     * rename, a scope edit — each one announcing a change it could not describe, because what
     * changed was not in the mail. Mail nobody can act on is mail nobody reads, including the
     * status changes that matter.
     *
     * <p>Being assigned to an assessment is still announced, to the person assigned, by the in-app
     * notification that {@code notifyUserById} sends.
     */
    private boolean worthAnnouncing(Assessment assessment, String previousStatus,
                                    LocalDateTime previousStartDate,
                                    LocalDateTime previousPlannedEndDate) {
        return !Objects.equals(previousStatus, assessment.getStatus())
                || !Objects.equals(previousStartDate, assessment.getStartDate())
                || !Objects.equals(previousPlannedEndDate, assessment.getPlannedEndDate());
    }

    private String subjectFor(com.faction.clientportal.model.EmailNotificationEvent event,
                              Assessment assessment) {
        return switch (event) {
            case ASSESSMENT_CREATED -> "New assessment: " + assessment.getName();
            case ASSESSMENT_COMPLETED -> "Assessment completed: " + assessment.getName();
            default -> "Assessment updated: " + assessment.getName();
        };
    }

    private void notifyUserById(String userId, String assessmentName, String link, String type) {
        if (userId == null || userId.isBlank()) return;
        userRepository.findById(userId).ifPresent(user -> {
            String title;
            String message;
            if ("ASSESSOR_ASSIGNED".equals(type)) {
                title = "You've been assigned to an assessment";
                message = "You have been assigned as an assessor on: " + assessmentName;
            } else {
                title = "New assessment created";
                message = "A new assessment has been created: " + assessmentName;
            }
            try {
                notificationService.send(user.getUsername(), title, message, type, link);
            } catch (Exception e) {
                log.warn("Failed to send notification to {}: {}", user.getUsername(), e.getMessage());
            }
        });
    }
}
