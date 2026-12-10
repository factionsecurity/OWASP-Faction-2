package com.faction.clientportal.service;

import com.faction.clientportal.dto.RiskAcceptanceDecisionRequest;
import com.faction.clientportal.dto.RiskAcceptanceRejectRequest;
import com.faction.clientportal.dto.RiskAcceptanceRequest;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentFile;
import com.faction.clientportal.model.EmailNotificationEvent;
import com.faction.clientportal.model.ExceptionSnapshot;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityComment;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.OrganizationRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.service.email.EventNotificationEmailSender;
import com.faction.clientportal.util.RichTextSanitizer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * App-owner risk acceptance on a finding: an owner with write access to the application requests
 * it, the security team approves or rejects, and internal editors may accept the risk directly.
 *
 * <p>The request lives in the finding's existing exception fields (approval {@code Requested}) plus
 * the requester and time; the exception values it replaced are kept in
 * {@link Vulnerability#getExceptionBeforeRequest()} so a withdrawal can put them back. While a
 * request is pending the finding's status and SLA are untouched.
 *
 * <p>Must not depend on {@link VulnerabilityService}: that service depends on this one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiskAcceptanceService {

    static final String STATUS_EXCEPTION = "Exception";
    static final String APPROVAL_REQUESTED = "Requested";
    static final String APPROVAL_APPROVED = "Approved";
    static final String APPROVAL_REJECTED = "Rejected";

    static final String CHOOSE_EXPIRY = "Choose an expiry date or No expiry";
    static final String ALREADY_APPROVED = "This finding already has an approved exception";
    static final String ALREADY_PENDING = "A risk acceptance request is already pending";
    static final String NOT_PENDING = "There is no pending risk acceptance request";
    static final String ALREADY_EXCEPTION = "This finding is already an exception";
    static final String NOT_OPEN = "Risk acceptance can only be requested on an open finding";
    static final String NEED_WRITE = "You need write access to this application to request risk acceptance";
    static final String JUSTIFICATION_REQUIRED = "A justification is required";
    static final String EXPIRY_IN_PAST = "The expiry date can't be in the past";
    static final String NOT_REQUESTER = "Another user's risk acceptance request is pending on this finding";

    private static final Set<String> EDIT_AUTHORITIES = Set.of(
            "super_admin",
            Permission.VULNERABILITIES_EDIT_ALL.getPermission(),
            Permission.VULNERABILITIES_EDIT_TEAM.getPermission(),
            Permission.VULNERABILITIES_EDIT_ASSESSMENT.getPermission());

    private final VulnerabilityRepository vulnerabilityRepository;
    private final AssessmentRepository assessmentRepository;
    private final ApplicationRepository applicationRepository;
    private final UserRepository userRepository;
    private final AccessScopeService accessScopeService;
    private final EffectiveUserService effectiveUserService;
    private final SlaService slaService;
    private final WorkflowCatalogService workflowCatalogService;
    private final AssessmentLockService assessmentLockService;
    private final OrganizationRepository organizationRepository;
    private final NotificationService notificationService;
    private final EventNotificationEmailSender eventEmailSender;
    private final StorageService storageService;

    static final String NOTIFICATION_TYPE = "RISK_ACCEPTANCE";

    // ── Request / withdraw ──────────────────────────────────────────────────

    public Vulnerability request(String assessmentId, String vulnId, RiskAcceptanceRequest req,
                                 Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        checkMayRequest(assessment, auth);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);

        String justification = requireJustification(req.getJustification());
        boolean noExpiry = requireOneExpiryChoice(req.getExpiryDate(), req.getNoExpiry());
        checkCanBeAccepted(vuln);
        // Any Exception status, whatever the approval: the pending rule excludes Exception, so a
        // request here would be invisible and could never be withdrawn or decided.
        if (STATUS_EXCEPTION.equals(vuln.getStatus())) {
            throw new IllegalArgumentException(ALREADY_EXCEPTION);
        }
        if (RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            throw new IllegalArgumentException(ALREADY_PENDING);
        }

        String username = auth.getName();
        vuln.setExceptionBeforeRequest(snapshot(vuln));
        vuln.setExceptionJustification(justification);
        vuln.setExceptionExpiryDate(noExpiry ? null : req.getExpiryDate());
        vuln.setExceptionNoExpiry(noExpiry);
        vuln.setExceptionApproval(APPROVAL_REQUESTED);
        vuln.setExceptionRequestedBy(username);
        vuln.setExceptionRequestedAt(LocalDateTime.now());

        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance requested** by " + name + ". Expiry: " + describeExpiry(vuln));
        Vulnerability saved = save(vuln, assessmentId, username);
        notifyRequested(assessment, saved, name);
        return saved;
    }

    public Vulnerability withdraw(String assessmentId, String vulnId, Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        accessScopeService.checkAssessmentAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            return vuln;
        }
        String username = auth.getName();
        boolean requester = username.equals(vuln.getExceptionRequestedBy());
        if (!requester && (isExternal(username) || !hasEditAuthority(auth))) {
            throw new AccessDeniedException("Only the requester or an exception editor can withdraw this request");
        }
        endPendingRequest(vuln, username, "withdrawn by " + resolveDisplayName(username));
        return save(vuln, assessmentId, username);
    }

    // ── Decisions (internal) ────────────────────────────────────────────────

    public Vulnerability approve(String assessmentId, String vulnId, RiskAcceptanceDecisionRequest req,
                                 Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        denyExternalUser(auth, "approve risk acceptance");
        accessScopeService.checkVulnerabilityEditAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            throw new IllegalArgumentException(NOT_PENDING);
        }

        RiskAcceptanceDecisionRequest overrides = req != null ? req : new RiskAcceptanceDecisionRequest();
        boolean overridesExpiry = overrides.getExpiryDate() != null || Boolean.TRUE.equals(overrides.getNoExpiry());
        if (overridesExpiry) {
            boolean noExpiry = requireOneExpiryChoice(overrides.getExpiryDate(), overrides.getNoExpiry());
            vuln.setExceptionExpiryDate(noExpiry ? null : overrides.getExpiryDate());
            vuln.setExceptionNoExpiry(noExpiry);
        }
        if (overrides.getJustification() != null && !overrides.getJustification().isBlank()) {
            vuln.setExceptionJustification(requireJustification(overrides.getJustification()));
        }

        String username = auth.getName();
        String requester = approvePending(vuln, assessment, username, "");
        Vulnerability saved = save(vuln, assessmentId, username);
        notifyApproved(assessment, saved, requester, username);
        return saved;
    }

    /**
     * Staff set a finding with a pending request to Exception through the status dropdown: that is
     * an approval of the proposal as it stands (justification, expiry, No expiry). Approves in
     * place and returns the requester to pass to {@link #notifyApproved} once the finding is saved,
     * or null when no request was pending (nothing changed). Does not save.
     */
    public String approvePendingOnStatusChange(Vulnerability vuln, Assessment assessment, String username) {
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            return null;
        }
        return approvePending(vuln, assessment, username, " (status set to Exception)");
    }

    /** Tells the requester, and the routing audiences, that the request was approved. Never throws. */
    public void notifyApproved(Assessment assessment, Vulnerability vuln, String requester, String username) {
        notifyDecided(assessment, vuln, requester, resolveDisplayName(username), null);
    }

    /** Consumes the pending request as approved and records it; returns the requester. */
    private String approvePending(Vulnerability vuln, Assessment assessment, String username, String how) {
        // markAccepted clears the request, so keep who made it for the notification.
        String requester = vuln.getExceptionRequestedBy();
        markAccepted(vuln, assessment);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance approved** by " + name + how + ". Expiry: " + describeExpiry(vuln));
        return requester;
    }

    public Vulnerability reject(String assessmentId, String vulnId, RiskAcceptanceRejectRequest req,
                                Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        denyExternalUser(auth, "reject risk acceptance");
        accessScopeService.checkVulnerabilityEditAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);
        if (req == null || req.getReason() == null || req.getReason().isBlank()) {
            throw new IllegalArgumentException("A reason is required");
        }
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            throw new IllegalArgumentException(NOT_PENDING);
        }

        // The proposal (justification, expiry) stays on the finding as the record of what was rejected.
        String username = auth.getName();
        String requester = vuln.getExceptionRequestedBy();
        vuln.setExceptionApproval(APPROVAL_REJECTED);
        clearRequest(vuln);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance rejected** by " + name + ": " + req.getReason().trim());
        Vulnerability saved = save(vuln, assessmentId, username);
        notifyDecided(assessment, saved, requester, name, req.getReason().trim());
        return saved;
    }

    /** Internal direct accept: final immediately. Consumes a pending request if there is one. */
    public Vulnerability accept(String assessmentId, String vulnId, RiskAcceptanceDecisionRequest req,
                                Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        denyExternalUser(auth, "accept risk");
        accessScopeService.checkVulnerabilityEditAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);

        String justification = requireJustification(req == null ? null : req.getJustification());
        boolean noExpiry = requireOneExpiryChoice(req.getExpiryDate(), req.getNoExpiry());
        checkCanBeAccepted(vuln);

        vuln.setExceptionJustification(justification);
        vuln.setExceptionExpiryDate(noExpiry ? null : req.getExpiryDate());
        vuln.setExceptionNoExpiry(noExpiry);

        String username = auth.getName();
        markAccepted(vuln, assessment);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk accepted** by " + name + ". Expiry: " + describeExpiry(vuln));
        return save(vuln, assessmentId, username);
    }

    // ── Notifications ───────────────────────────────────────────────────────

    /**
     * Tells whoever is accountable for the finding (its remediation owner, or the organization's
     * remediation owners when it has none) and then mails the switchable audiences. Never throws:
     * the request is already saved, and a failed notification must not undo it.
     */
    private void notifyRequested(Assessment assessment, Vulnerability vuln, String requesterName) {
        try {
            String vulnName = findingName(vuln);
            String message = requesterName + " asked for the risk on \"" + vulnName + "\" to be accepted.";
            for (String username : accountableUsernames(assessment, vuln)) {
                notifyUser(username, "Risk acceptance requested", message, vuln);
            }
            sendEvent(EmailNotificationEvent.RISK_ACCEPTANCE_REQUESTED, assessment, vuln,
                    "Risk acceptance requested: " + vulnName, "Risk acceptance requested",
                    requesterName + " asked for the risk on \"" + vulnName + "\" to be accepted.",
                    null);
        } catch (Exception e) {
            log.warn("Could not send risk acceptance request notifications for {}: {}",
                    vuln.getId(), e.getMessage());
        }
    }

    private void notifyDecided(Assessment assessment, Vulnerability vuln, String requester,
                               String deciderName, String rejectionReason) {
        try {
            boolean rejected = rejectionReason != null;
            String verb = rejected ? "rejected" : "approved";
            String vulnName = findingName(vuln);
            String message = "Your risk acceptance request for \"" + vulnName + "\" was " + verb
                    + " by " + deciderName + (rejected ? ": " + rejectionReason : ".");
            if (requester != null && !requester.isBlank()) {
                notifyUser(requester, "Risk acceptance " + verb, message, vuln);
            }
            sendEvent(EmailNotificationEvent.RISK_ACCEPTANCE_DECIDED, assessment, vuln,
                    "Risk acceptance " + verb + ": " + vulnName, "Risk acceptance " + verb,
                    "The risk acceptance request for \"" + vulnName + "\" was " + verb + " by "
                            + deciderName + ".",
                    rejectionReason);
        } catch (Exception e) {
            log.warn("Could not send risk acceptance decision notifications for {}: {}",
                    vuln.getId(), e.getMessage());
        }
    }

    private void notifyUser(String username, String title, String message, Vulnerability vuln) {
        try {
            notificationService.send(username, title, message, NOTIFICATION_TYPE,
                    "/vulnerabilities?vuln=" + vuln.getId());
        } catch (Exception e) {
            log.warn("Could not notify {} about risk acceptance on {}: {}",
                    username, vuln.getId(), e.getMessage());
        }
    }

    private void sendEvent(EmailNotificationEvent event, Assessment assessment, Vulnerability vuln,
                           String subject, String title, String line, String reason) {
        List<String[]> details = new ArrayList<>();
        details.add(new String[]{"Finding", findingName(vuln)});
        details.add(new String[]{"Assessment", assessment.getName()});
        details.add(new String[]{"Expiry", describeExpiry(vuln)});
        if (reason != null && !reason.isBlank()) {
            details.add(new String[]{"Reason", reason});
        }
        eventEmailSender.send(EventNotificationEmailSender.Event.builder()
                .key(event.key())
                .event(event)
                .assessment(assessment)
                .vulnerability(vuln)
                .subject(subject)
                .title(title)
                .lines(List.of(line))
                .details(details)
                .ctaLabel("View the finding")
                .ctaLink("/vulnerabilities?vuln=" + vuln.getId())
                // The owners were told directly above; the routing table is for everyone else.
                .includeRemediationOwners(false)
                .build());
    }

    /** The finding's remediation owner, or the organization's when it has none (live accounts only). */
    private List<String> accountableUsernames(Assessment assessment, Vulnerability vuln) {
        List<String> ids = new ArrayList<>();
        if (vuln.getRemediationOwnerId() != null && !vuln.getRemediationOwnerId().isBlank()) {
            ids.add(vuln.getRemediationOwnerId());
        } else if (assessment.getApplicationId() != null) {
            applicationRepository.findById(assessment.getApplicationId())
                    .map(Application::getOrganizationId)
                    .flatMap(orgId -> orgId == null ? Optional.empty() : organizationRepository.findById(orgId))
                    .ifPresent(org -> {
                        if (org.getRemediationOwnerIds() != null) ids.addAll(org.getRemediationOwnerIds());
                    });
        }
        Set<String> usernames = new LinkedHashSet<>();
        for (String id : ids) {
            userRepository.findById(id)
                    .filter(u -> u.getDeletedAt() == null && u.getDisabledAt() == null)
                    .map(User::getUsername)
                    .ifPresent(usernames::add);
        }
        return new ArrayList<>(usernames);
    }

    private static String findingName(Vulnerability vuln) {
        return vuln.getName() != null && !vuln.getName().isBlank() ? vuln.getName() : "a finding";
    }

    // ── Shared rules ────────────────────────────────────────────────────────

    /**
     * Whether the caller may request risk acceptance (and attach its evidence files) on this
     * assessment's application. The caller must reach the assessment, and an external user must be
     * able to write the application ({@link AccessScopeService#canWriteApplication}: a WRITE
     * assignment, or org membership when they have no application assignments). Internal and
     * machine principals, which have no application assignments, need a vulnerability edit
     * authority instead.
     */
    public void checkMayRequest(Assessment assessment, Authentication auth) {
        accessScopeService.checkAssessmentAccess(auth, assessment);
        Optional<User> user = auth == null ? Optional.empty() : effectiveUserService.resolve(auth.getName());
        boolean external = user.map(u -> Boolean.FALSE.equals(u.getIsInternal())).orElse(false);
        if (!external) {
            if (hasEditAuthority(auth)) {
                return;
            }
            throw new AccessDeniedException(NEED_WRITE);
        }
        Application application = assessment.getApplicationId() == null ? null
                : applicationRepository.findById(assessment.getApplicationId()).orElse(null);
        if (application == null || !accessScopeService.canWriteApplication(user.get(), application)) {
            throw new AccessDeniedException(NEED_WRITE);
        }
    }

    /**
     * Whether a caller who is not an exception editor (an App Owner) may add or remove justification
     * files on this finding right now: only where they could request risk acceptance (an open
     * finding that is not already an exception), and, while a request is pending, only if it is
     * their own. Staff evidence on a live or approved exception is therefore out of their reach.
     */
    public void checkMayChangeEvidence(Vulnerability vuln, String username) {
        checkCanBeAccepted(vuln);
        if (STATUS_EXCEPTION.equals(vuln.getStatus())) {
            throw new IllegalArgumentException(ALREADY_EXCEPTION);
        }
        if (RiskAcceptanceRules.riskAcceptancePending(vuln)
                && (username == null || !username.equals(vuln.getExceptionRequestedBy()))) {
            throw new AccessDeniedException(NOT_REQUESTER);
        }
    }

    /**
     * Ends a pending request: restores the exception values it replaced, removes the justification
     * files the requester attached for it, clears the requester and the snapshot, and appends
     * {@code "**Risk acceptance request ended**: " + why}. Does not save.
     *
     * @return whether a request was pending and has been ended
     */
    public boolean endPendingRequest(Vulnerability vuln, String username, String why) {
        return endPendingRequest(vuln, username, why, true);
    }

    /**
     * As {@link #endPendingRequest(Vulnerability, String, String)}; with {@code restorePrevious}
     * false the finding's current exception values are kept and the snapshot is just discarded
     * (used when an edit has already written the values that should win).
     */
    public boolean endPendingRequest(Vulnerability vuln, String username, String why, boolean restorePrevious) {
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            return false;
        }
        if (restorePrevious) {
            ExceptionSnapshot before = vuln.getExceptionBeforeRequest();
            if (before == null) {
                before = new ExceptionSnapshot();
            }
            vuln.setExceptionNumber(before.getExceptionNumber());
            vuln.setExceptionStartDate(before.getExceptionStartDate());
            vuln.setExceptionApproval(before.getExceptionApproval());
            vuln.setExceptionState(before.getExceptionState());
            vuln.setExceptionExpiryDate(before.getExceptionExpiryDate());
            vuln.setExceptionJustification(before.getExceptionJustification());
            vuln.setExceptionNoExpiry(Boolean.TRUE.equals(before.getExceptionNoExpiry()));
            List<String> removed = removeRequestFiles(vuln);
            if (!removed.isEmpty()) {
                why = why + ". Removed the justification files attached for it: " + String.join(", ", removed);
            }
        }
        clearRequest(vuln);
        appendSystemComment(vuln, username, resolveDisplayName(username),
                "**Risk acceptance request ended**: " + why);
        return true;
    }

    /**
     * Deletes the justification files the requester attached for the pending request: their own
     * uploads since the previous risk acceptance decision on the finding (which covers the files
     * attached while composing the request, before it was submitted). An internal requester with
     * no earlier decision only loses what they uploaded after submitting, so staff evidence that
     * predates the flow is never touched. Returns the removed file names.
     */
    private List<String> removeRequestFiles(Vulnerability vuln) {
        String requester = vuln.getExceptionRequestedBy();
        LocalDateTime requestedAt = vuln.getExceptionRequestedAt();
        if (requester == null || requestedAt == null || vuln.getExceptionFiles() == null
                || vuln.getExceptionFiles().isEmpty()) {
            return List.of();
        }
        LocalDateTime since = previousRiskDecisionAt(vuln, requestedAt);
        if (since == null && !isExternal(requester)) {
            since = requestedAt;
        }
        List<String> removed = new ArrayList<>();
        List<AssessmentFile> keep = new ArrayList<>();
        for (AssessmentFile file : vuln.getExceptionFiles()) {
            boolean attachedForRequest = requester.equals(file.getUploadedBy())
                    && (since == null || (file.getUploadedAt() != null && !file.getUploadedAt().isBefore(since)));
            if (!attachedForRequest) {
                keep.add(file);
                continue;
            }
            try {
                if (file.getStorageKey() != null) {
                    storageService.deleteObject(file.getStorageKey());
                }
            } catch (Exception e) {
                log.warn("Could not delete justification file {} of {}: {}",
                        file.getId(), vuln.getId(), e.getMessage());
            }
            removed.add(file.getFileName());
        }
        vuln.setExceptionFiles(keep);
        return removed;
    }

    /** When the last risk acceptance system comment before {@code before} was written, or null. */
    private static LocalDateTime previousRiskDecisionAt(Vulnerability vuln, LocalDateTime before) {
        if (vuln.getComments() == null) {
            return null;
        }
        LocalDateTime latest = null;
        for (VulnerabilityComment c : vuln.getComments()) {
            if (c.isSystemGenerated() && c.getContent() != null && c.getContent().startsWith("**Risk accept")
                    && c.getCreatedAt() != null && c.getCreatedAt().isBefore(before)
                    && (latest == null || c.getCreatedAt().isAfter(latest))) {
                latest = c.getCreatedAt();
            }
        }
        return latest;
    }

    /** Exactly one of an expiry date (today or later) or No expiry; returns whether it is No expiry. */
    private static boolean requireOneExpiryChoice(LocalDateTime expiryDate, Boolean noExpiry) {
        boolean none = Boolean.TRUE.equals(noExpiry);
        if (none == (expiryDate != null)) {
            throw new IllegalArgumentException(CHOOSE_EXPIRY);
        }
        if (expiryDate != null && expiryDate.toLocalDate().isBefore(LocalDate.now())) {
            throw new IllegalArgumentException(EXPIRY_IN_PAST);
        }
        return none;
    }

    /** The sanitized justification; refused when nothing visible is left (markup alone isn't one). */
    private static String requireJustification(String html) {
        String sanitized = RichTextSanitizer.sanitize(html);
        if (!RichTextSanitizer.hasVisibleContent(sanitized)) {
            throw new IllegalArgumentException(JUSTIFICATION_REQUIRED);
        }
        return sanitized;
    }

    private static void checkCanBeAccepted(Vulnerability vuln) {
        if (STATUS_EXCEPTION.equals(vuln.getStatus()) && APPROVAL_APPROVED.equals(vuln.getExceptionApproval())) {
            throw new IllegalArgumentException(ALREADY_APPROVED);
        }
        if (vuln.getOpenedAt() == null || vuln.getClosedAt() != null) {
            throw new IllegalArgumentException(NOT_OPEN);
        }
    }

    /**
     * Status Exception, approval Approved, start date now (a new exception, so an earlier lapsed
     * one's start date doesn't carry over), request consumed, SLA refreshed.
     */
    private void markAccepted(Vulnerability vuln, Assessment assessment) {
        vuln.setStatus(STATUS_EXCEPTION);
        vuln.setExceptionApproval(APPROVAL_APPROVED);
        vuln.setExceptionStartDate(LocalDateTime.now());
        clearRequest(vuln);
        slaService.refresh(vuln, workflowCatalogService.forAssessment(assessment));
    }

    private static void clearRequest(Vulnerability vuln) {
        vuln.setExceptionRequestedBy(null);
        vuln.setExceptionRequestedAt(null);
        vuln.setExceptionBeforeRequest(null);
    }

    private static ExceptionSnapshot snapshot(Vulnerability vuln) {
        return ExceptionSnapshot.builder()
                .exceptionNumber(vuln.getExceptionNumber())
                .exceptionStartDate(vuln.getExceptionStartDate())
                .exceptionApproval(vuln.getExceptionApproval())
                .exceptionState(vuln.getExceptionState())
                .exceptionExpiryDate(vuln.getExceptionExpiryDate())
                .exceptionJustification(vuln.getExceptionJustification())
                .exceptionNoExpiry(vuln.getExceptionNoExpiry())
                .build();
    }

    private static String describeExpiry(Vulnerability vuln) {
        if (Boolean.TRUE.equals(vuln.getExceptionNoExpiry()) || vuln.getExceptionExpiryDate() == null) {
            return "No expiry";
        }
        return vuln.getExceptionExpiryDate().toLocalDate().toString();
    }

    private Vulnerability save(Vulnerability vuln, String assessmentId, String username) {
        vuln.setLastUpdatedBy(username);
        vuln.setUpdatedAt(LocalDateTime.now());
        Vulnerability saved = vulnerabilityRepository.save(vuln);
        assessmentLockService.broadcastVulnerabilitiesChanged(assessmentId, "updated", saved.getId());
        return saved;
    }

    // ── Caller helpers ──────────────────────────────────────────────────────

    /**
     * Refuses a customer-side account (one flagged {@code isInternal = false}); an unresolvable
     * (machine) principal passes. Same rule as {@code VulnerabilityService.denyExternalUser}.
     */
    private void denyExternalUser(Authentication auth, String action) {
        if (auth != null && isExternal(auth.getName())) {
            throw new AccessDeniedException("External users cannot " + action);
        }
    }

    private boolean isExternal(String username) {
        return effectiveUserService.resolve(username)
                .map(u -> Boolean.FALSE.equals(u.getIsInternal()))
                .orElse(false);
    }

    private static boolean hasEditAuthority(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(EDIT_AUTHORITIES::contains);
    }

    private String resolveDisplayName(String username) {
        return userRepository.findByUsername(username)
                .map(u -> {
                    String name = ((u.getFirstName() != null ? u.getFirstName() : "") + " "
                            + (u.getLastName() != null ? u.getLastName() : "")).trim();
                    return name.isEmpty() ? username : name;
                })
                .orElse(username);
    }

    private static void appendSystemComment(Vulnerability vuln, String userId, String displayName, String content) {
        LocalDateTime now = LocalDateTime.now();
        VulnerabilityComment comment = VulnerabilityComment.builder()
                .id(UUID.randomUUID().toString())
                .authorId(userId)
                .authorName(displayName)
                .content(content)
                .systemGenerated(true)
                .createdAt(now)
                .updatedAt(now)
                .build();
        if (vuln.getComments() == null) {
            vuln.setComments(new ArrayList<>());
        }
        vuln.getComments().add(comment);
    }

    private Assessment getAssessmentOrThrow(String assessmentId) {
        return assessmentRepository.findByIdAndDeletedAtIsNull(assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assessment not found: " + assessmentId));
    }

    private Vulnerability getVulnOrThrow(String assessmentId, String vulnId) {
        return vulnerabilityRepository.findByIdAndAssessmentIdAndDeletedAtIsNull(vulnId, assessmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Vulnerability not found: " + vulnId));
    }
}
