package com.faction.clientportal.audit;

import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentFile;
import com.faction.clientportal.model.EngagementUrl;
import com.faction.clientportal.model.LoginOption;
import com.faction.clientportal.model.Role;
import com.faction.clientportal.model.Stakeholder;
import com.faction.clientportal.model.User;
import com.faction.clientportal.model.Vulnerability;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;

/**
 * How the activity log shows core's main records. Labels are the ones the screens use: the finding
 * drawer and form, the assessment's Edit info dialog and scheduling form, the Users and Roles
 * pages. Settings records are in {@link SettingsActivityDescriptors}; records the log only names are in
 * {@link NamingActivityDescriptors}.
 */
@Configuration
public class CoreActivityDescriptors {

    @Bean
    ActivityRecordDescriptor<Vulnerability> vulnerabilityActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(Vulnerability.class, "vulnerability")
                .name(Vulnerability::getName)
                .context(v -> names.applicationAndAssessment(v.getAssessmentId()))
                .field("name", "Name")
                .field("severity", "Severity")
                .field("likelihood", "Likelihood")
                .field("impact", "Impact")
                .field("cvssScore", "CVSS Score")
                .field("cvssString", "CVSS Vector")
                .field("assetLocation", "Asset / Location")
                .longText("description", "Description")
                .longText("recommendation", "Recommendation")
                .longText("details", "Technical Details")
                .field("trackingId", "Tracking ID")
                .field("order", "Order")
                .field("status", "Status")
                .field("openedAt", "Opened")
                .field("closedAt", "Closed")
                .field("plannedRemediationDate", "Planned remediation date")
                .longText("remediationPlan", "Remediation plan")
                .field("remediationOwnerId", "Remediation Owner", names::user)
                .longText("fieldValues", "Additional Fields")
                .longText("comments", "Comments")
                .collection("subscribers", "Subscribers", names::userByUsername)
                .field("exceptionNumber", "Exception Number")
                .field("exceptionStartDate", "Exception Start Date")
                .field("exceptionApproval", "Exception Approval")
                .field("exceptionState", "Exception State")
                .field("exceptionExpiryDate", "Exception Expiry Date")
                .longText("exceptionJustification", "Business Justification")
                .field("exceptionNoExpiry", "Exception Without Expiry")
                .field("exceptionRequestedBy", "Risk Acceptance Requested By", names::userByUsername)
                .field("exceptionRequestedAt", "Risk Acceptance Requested")
                .collection("exceptionFiles", "Justification Files", AssessmentFile::getFileName)
                .field("section", "Section")
                .field("assessmentId", "Assessment", names::assessment)
                .field("vulnerabilityCategoryId", "Category", names::category)
                .field("deletedAt", "Deleted at")
                // Set by the system: SLA dates, the template snapshot, provenance, bookkeeping.
                .ignore("dueAt", "warningAt", "fieldDefinitions", "reportTemplateId", "reportTemplateVersion",
                        "carriedForwardFromId", "createdBy", "lastUpdatedBy", "createdAt", "updatedAt",
                        "warningNotifiedAt", "pastDueNotifiedAt", "pastDueReminderCount",
                        // A copy of the exception fields above, kept to restore them; the restored
                        // values show up as changes to those fields themselves.
                        "exceptionBeforeRequest")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<Assessment> assessmentActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(Assessment.class, "assessment")
                .name(Assessment::getName)
                .context(a -> names.application(a.getApplicationId()))
                .field("name", "Name")
                .field("applicationId", "Application", names::application)
                .field("assessmentTypeId", "Assessment Type", names::assessmentType)
                .field("workflowId", "Workflow", names::workflow)
                .field("campaignId", "Campaign", names::campaign)
                .field("teamId", "Team", names::team)
                .field("reportTemplateId", "Template", names::reportTemplate)
                .longText("fieldValues", "Field values")
                .field("status", "Status")
                .field("assessorId", "Assessor", names::user)
                .collection("assessorIds", "Assessors", names::user)
                .field("engagementManagerId", "Engagement Manager", names::user)
                .field("remediationManagerId", "Remediation Manager", names::user)
                .field("startDate", "Start Date")
                .field("plannedEndDate", "Planned End Date")
                .field("completedDate", "Completed date")
                .longText("scope", "Scope")
                .collection("engagementUrls", "URLs in Scope", EngagementUrl::getUrl)
                .collection("stakeholders", "Stakeholders", CoreActivityDescriptors::stakeholder)
                .collection("attachments", "Attachments", AssessmentFile::getFileName)
                .secret("reportPasswordEncrypted", "Report password")
                .field("deletedAt", "Deleted at")
                .field("peerReviewStatus", "Peer review status")
                // Derived from the application, snapshotted from the template, or stamped by the system.
                .ignore("organizationId", "reportTemplateVersion", "templateName", "templateCss", "templateFont",
                        "templatePalette", "scoringType", "templateFileId", "sections", "fieldDefinitions",
                        "assessmentDate", "peerReviewedAt", "generatedReportFileId", "reportGeneratedAt",
                        "retestReportGeneratedAt", "createdBy", "lastUpdatedBy", "createdAt", "updatedAt",
                        "activePeerReviewId", "autoScheduledSuccessorId")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<User> userActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(User.class, "user")
                .name(User::getUsername)
                .field("username", "Username")
                .field("email", "Email")
                .field("firstName", "First Name")
                .field("lastName", "Last Name")
                .secret("password", "Password")
                .field("loginOption", "Login Method", CoreActivityDescriptors::loginMethod)
                .collection("roleIds", "Roles", names::role)
                .collection("teamIds", "Teams", names::team)
                .collection("organizationIds", "Organizations", names::organization)
                .collection("subOrganizationIds", "Sub-organizations", names::subOrganization)
                .field("isInternal", "Type", (Boolean internal) -> internal == null ? null
                        : internal ? "Internal" : "External")
                .field("disabledAt", "Status", (LocalDateTime at) -> at == null ? "Active" : "Disabled")
                .field("lockedUntil", "Locked until")
                .longText("profileImageId", "Profile image")
                .field("deletedAt", "Deleted at")
                // Sign-in bookkeeping and derived values: a sign-in must never read as an edit.
                .ignore("lastLogin", "failedLoginAttempts", "recentAssumedRoles", "profileImageKey", "createdAt")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<Role> roleActivity() {
        return ActivityRecordDescriptor.of(Role.class, "role")
                .name(Role::getName)
                .field("name", "Name")
                .field("description", "Description")
                .collection("permissions", "Permissions")
                .field("externalRole", "External role")
                .build();
    }

    private static String stakeholder(Stakeholder stakeholder) {
        if (stakeholder.getEmail() == null || stakeholder.getEmail().isBlank()) return stakeholder.getName();
        if (stakeholder.getName() == null || stakeholder.getName().isBlank()) return stakeholder.getEmail();
        return stakeholder.getName() + " <" + stakeholder.getEmail() + ">";
    }

    private static String loginMethod(LoginOption option) {
        if (option == null) return null;
        return switch (option) {
            case NATIVE -> "Password";
            case SAML2 -> "SAML 2.0";
            case OPENID -> "OpenID Connect";
        };
    }
}
