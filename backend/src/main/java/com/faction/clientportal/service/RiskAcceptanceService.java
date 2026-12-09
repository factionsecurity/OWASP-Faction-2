package com.faction.clientportal.service;

import com.faction.clientportal.dto.RiskAcceptanceDecisionRequest;
import com.faction.clientportal.dto.RiskAcceptanceRejectRequest;
import com.faction.clientportal.dto.RiskAcceptanceRequest;
import com.faction.clientportal.exception.ResourceNotFoundException;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.ExceptionSnapshot;
import com.faction.clientportal.model.Permission;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityComment;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.UserRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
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

    // ── Request / withdraw ──────────────────────────────────────────────────

    public Vulnerability request(String assessmentId, String vulnId, RiskAcceptanceRequest req,
                                 Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        checkMayRequest(assessment, auth);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);

        if (req.getJustification() == null || req.getJustification().isBlank()) {
            throw new IllegalArgumentException("A justification is required");
        }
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
        vuln.setExceptionJustification(req.getJustification());
        vuln.setExceptionExpiryDate(noExpiry ? null : req.getExpiryDate());
        vuln.setExceptionNoExpiry(noExpiry);
        vuln.setExceptionApproval(APPROVAL_REQUESTED);
        vuln.setExceptionRequestedBy(username);
        vuln.setExceptionRequestedAt(LocalDateTime.now());

        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance requested** by " + name + ". Expiry: " + describeExpiry(vuln));
        return save(vuln, assessmentId, username);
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
        accessScopeService.checkAssessmentAccess(auth, assessment);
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
            vuln.setExceptionJustification(overrides.getJustification());
        }

        String username = auth.getName();
        markAccepted(vuln, assessment);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance approved** by " + name + ". Expiry: " + describeExpiry(vuln));
        return save(vuln, assessmentId, username);
    }

    public Vulnerability reject(String assessmentId, String vulnId, RiskAcceptanceRejectRequest req,
                                Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        denyExternalUser(auth, "reject risk acceptance");
        accessScopeService.checkAssessmentAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);
        if (req == null || req.getReason() == null || req.getReason().isBlank()) {
            throw new IllegalArgumentException("A reason is required");
        }
        if (!RiskAcceptanceRules.riskAcceptancePending(vuln)) {
            throw new IllegalArgumentException(NOT_PENDING);
        }

        // The proposal (justification, expiry) stays on the finding as the record of what was rejected.
        String username = auth.getName();
        vuln.setExceptionApproval(APPROVAL_REJECTED);
        clearRequest(vuln);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk acceptance rejected** by " + name + ": " + req.getReason().trim());
        return save(vuln, assessmentId, username);
    }

    /** Internal direct accept: final immediately. Consumes a pending request if there is one. */
    public Vulnerability accept(String assessmentId, String vulnId, RiskAcceptanceDecisionRequest req,
                                Authentication auth) {
        Assessment assessment = getAssessmentOrThrow(assessmentId);
        denyExternalUser(auth, "accept risk");
        accessScopeService.checkAssessmentAccess(auth, assessment);
        Vulnerability vuln = getVulnOrThrow(assessmentId, vulnId);

        if (req == null || req.getJustification() == null || req.getJustification().isBlank()) {
            throw new IllegalArgumentException("A justification is required");
        }
        boolean noExpiry = requireOneExpiryChoice(req.getExpiryDate(), req.getNoExpiry());
        checkCanBeAccepted(vuln);

        vuln.setExceptionJustification(req.getJustification());
        vuln.setExceptionExpiryDate(noExpiry ? null : req.getExpiryDate());
        vuln.setExceptionNoExpiry(noExpiry);

        String username = auth.getName();
        markAccepted(vuln, assessment);
        String name = resolveDisplayName(username);
        appendSystemComment(vuln, username, name,
                "**Risk accepted** by " + name + ". Expiry: " + describeExpiry(vuln));
        return save(vuln, assessmentId, username);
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
     * Ends a pending request: restores the exception values it replaced, clears the requester and
     * the snapshot, and appends {@code "**Risk acceptance request ended**: " + why}. Does not save.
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
        }
        clearRequest(vuln);
        appendSystemComment(vuln, username, resolveDisplayName(username),
                "**Risk acceptance request ended**: " + why);
        return true;
    }

    /** Exactly one of an expiry date or No expiry; returns whether it is No expiry. */
    private static boolean requireOneExpiryChoice(LocalDateTime expiryDate, Boolean noExpiry) {
        boolean none = Boolean.TRUE.equals(noExpiry);
        if (none == (expiryDate != null)) {
            throw new IllegalArgumentException(CHOOSE_EXPIRY);
        }
        return none;
    }

    private static void checkCanBeAccepted(Vulnerability vuln) {
        if (STATUS_EXCEPTION.equals(vuln.getStatus()) && APPROVAL_APPROVED.equals(vuln.getExceptionApproval())) {
            throw new IllegalArgumentException(ALREADY_APPROVED);
        }
        if (vuln.getOpenedAt() == null || vuln.getClosedAt() != null) {
            throw new IllegalArgumentException(NOT_OPEN);
        }
    }

    /** Status Exception, approval Approved, start date if unset, request consumed, SLA refreshed. */
    private void markAccepted(Vulnerability vuln, Assessment assessment) {
        vuln.setStatus(STATUS_EXCEPTION);
        vuln.setExceptionApproval(APPROVAL_APPROVED);
        if (vuln.getExceptionStartDate() == null) {
            vuln.setExceptionStartDate(LocalDateTime.now());
        }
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
