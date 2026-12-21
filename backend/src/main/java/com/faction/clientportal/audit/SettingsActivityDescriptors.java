package com.faction.clientportal.audit;

import com.faction.clientportal.model.AiAnonymizationConfig;
import com.faction.clientportal.model.AiProviderConfig;
import com.faction.clientportal.model.ApplicationIdConfig;
import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.EmailConfig;
import com.faction.clientportal.model.EmailNotificationConfig;
import com.faction.clientportal.model.EntityFieldConfig;
import com.faction.clientportal.model.OrganizationDashboardConfig;
import com.faction.clientportal.model.PasswordPolicy;
import com.faction.clientportal.model.RegionConfig;
import com.faction.clientportal.model.RemediationStage;
import com.faction.clientportal.model.TerminologyConfig;
import com.faction.clientportal.model.UserDefinedField;
import com.faction.clientportal.model.VulnerabilityIdConfig;
import com.faction.clientportal.model.VulnerabilitySla;
import com.faction.clientportal.model.WebSearchConfig;
import com.faction.clientportal.service.ai.DelegatedAiRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * How the activity log shows the settings edited from Administration. Each is described only in a
 * request to its own screen's handlers — so each record type here is the type those handlers
 * declare (a renamed handler type needs its descriptor renamed too; {@code ActivityDetailTest}
 * checks they match). Singletons are named by their type alone, and their first save is shown as
 * changes from the defaults the install was running on.
 */
@Configuration
public class SettingsActivityDescriptors {

    @Bean
    ActivityRecordDescriptor<PasswordPolicy> passwordPolicyActivity() {
        return ActivityRecordDescriptor.of(PasswordPolicy.class, "password policy")
                .settings(() -> PasswordPolicy.builder().build())
                .field("maxFailedLoginAttempts", "Failed attempts before lockout")
                .field("lockoutDurationMinutes", "Lockout lasts")
                .field("minimumLength", "Minimum length")
                .field("requireUppercase", "Must contain an uppercase letter")
                .field("requireLowercase", "Must contain a lowercase letter")
                .field("requireDigit", "Must contain a number")
                .field("requireSymbol", "Must contain a symbol")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<LogRetentionConfig> logRetentionActivity() {
        return ActivityRecordDescriptor.of(LogRetentionConfig.class, "log retention")
                .settings(() -> LogRetentionConfig.builder().build())
                .field("days", "Keep logs for")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<TerminologyConfig> terminologyActivity() {
        return ActivityRecordDescriptor.of(TerminologyConfig.class, "terminology settings")
                .settings(() -> TerminologyConfig.builder().build())
                .field("organizationSingular", "Organization (singular)")
                .field("organizationPlural", "Organizations (plural)")
                .field("subOrganizationSingular", "Sub-organization (singular)")
                .field("subOrganizationPlural", "Sub-organizations (plural)")
                .field("severityCritical", "Critical")
                .field("severityHigh", "High")
                .field("severityMedium", "Medium")
                .field("severityLow", "Low")
                .field("severityInformational", "Informational")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<RegionConfig> regionActivity() {
        return ActivityRecordDescriptor.of(RegionConfig.class, "region settings")
                .settings(() -> RegionConfig.builder().build())
                .collection("regions", "Regions")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<ApplicationIdConfig> applicationIdActivity() {
        return ActivityRecordDescriptor.of(ApplicationIdConfig.class, "application ID settings")
                // What ApplicationIdConfigService creates on first use.
                .settings(() -> ApplicationIdConfig.builder().prefix("ASMT").nextNumber(1).padding(0)
                        .enabled(true).build())
                .field("prefix", "Prefix")
                .field("nextNumber", "Next Number")
                .field("padding", "Padding")
                .field("enabled", "Enable auto-generated appIds")
                .ignore("createdBy", "lastUpdatedBy", "createdAt", "updatedAt")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<VulnerabilityIdConfig> vulnerabilityIdActivity() {
        return ActivityRecordDescriptor.of(VulnerabilityIdConfig.class, "vulnerability ID settings")
                // What VulnerabilityIdService seeds the row with.
                .settings(() -> VulnerabilityIdConfig.builder().build())
                .field("prefix", "Prefix")
                // Moves on every create; not a setting anyone edits.
                .ignore("nextNumber")
                .ignore("createdBy", "lastUpdatedBy", "createdAt", "updatedAt")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<OrganizationDashboardConfig> organizationDashboardActivity() {
        return ActivityRecordDescriptor.of(OrganizationDashboardConfig.class, "organizational dashboard settings")
                .settings(() -> OrganizationDashboardConfig.builder().build())
                .field("showExceptions", "Show exceptions")
                .field("showPlannedRemediation", "Show planned remediation")
                .field("exceptionsTrackedAsOpen", "Exclude exceptions from SLA tracking")
                .ignore("updatedAt", "updatedBy")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<EmailConfig> emailActivity() {
        return ActivityRecordDescriptor.of(EmailConfig.class, "email settings")
                .settings(() -> EmailConfig.builder().build())
                .field("enabled", "Enabled")
                .field("provider", "Email Provider")
                .field("host", "SMTP Host")
                .field("port", "Port")
                .field("security", "Security")
                .field("authEnabled", "Require authentication")
                .field("username", "Username")
                .secret("encryptedPassword", "Password")
                .field("fromName", "From Name")
                .field("fromEmail", "From Email")
                .longText("logoBase64", "Email Logo")
                .ignore("logoMimeType")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<EmailNotificationConfig> emailNotificationActivity() {
        return ActivityRecordDescriptor.of(EmailNotificationConfig.class, "email notification settings")
                .settings(() -> EmailNotificationConfig.builder().build())
                .field("enabled", "Enabled")
                .longText("events", "Events")
                .field("pastDueRepeatCount", "Number of repeats")
                .field("pastDueRepeatIntervalDays", "Days between repeats")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<WebSearchConfig> webSearchActivity() {
        return ActivityRecordDescriptor.of(WebSearchConfig.class, "web search settings")
                .settings(() -> WebSearchConfig.builder().build())
                .field("enabled", "Web Search")
                .field("allowInAskAi", "Allow web search in \"Ask AI\" queries")
                .field("provider", "Provider")
                .secret("encryptedApiKey", "API Key")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AiAnonymizationConfig> aiAnonymizationActivity() {
        return ActivityRecordDescriptor.of(AiAnonymizationConfig.class, "AI anonymization settings")
                .settings(() -> AiAnonymizationConfig.builder().build())
                .field("enabled", "Anonymization")
                .field("presidioUrl", "Presidio Analyzer URL")
                .field("scoreThreshold", "Match Threshold")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AiProviderConfig> aiProviderActivity(DelegatedAiRunner delegatedAiRunner) {
        return ActivityRecordDescriptor.of(AiProviderConfig.class, "AI provider")
                .onlyWhenDeclared()
                .name(AiProviderConfig::getName)
                .field("name", "Name")
                .field("providerType", "Provider")
                .field("baseUrl", "Base URL")
                .secret("encryptedApiKey", "API Key")
                .field("apiVersion", "API Version")
                // Which delegated kind runs requests (e.g. GitHub Copilot): an identifier, never a
                // credential — the delegate keeps its own per-user sign-in. Shown as the picker shows it.
                .field("delegateKey", "Delegated Provider", (String key) -> key == null ? null
                        : delegatedAiRunner.kinds().stream().filter(kind -> kind.key().equals(key))
                                .map(DelegatedAiRunner.Kind::label).findFirst().orElse(key))
                .collection("models", "Enabled Models")
                .field("defaultModel", "Default Model")
                .field("enabled", "Enabled")
                // "Make default": the badge the provider list shows.
                .field("defaultProvider", "Default")
                .ignore("createdAt", "updatedAt")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<EntityFieldConfig> entityFieldActivity() {
        return ActivityRecordDescriptor.of(EntityFieldConfig.class, "custom field settings")
                .settings(() -> EntityFieldConfig.builder().build())
                .name(config -> ActivityRecordDescriptor.display(config.getScope()))
                .collection("fieldDefinitions", "Fields", UserDefinedField::getDisplayName)
                // Which entity the fields belong to: fixed when the row is created, and its name.
                .ignore("scope", "lastUpdatedBy", "updatedAt")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AssessmentWorkflow> workflowActivity() {
        return ActivityRecordDescriptor.of(AssessmentWorkflow.class, "workflow")
                // Not a singleton: a created workflow shows no changes, like any created record.
                .onlyWhenDeclared()
                .name(AssessmentWorkflow::getName)
                .field("name", "Name")
                .field("archived", "Archived")
                .collection("statuses", "Status List")
                .field("newAssessmentStatus", "New Assessment")
                .field("inProgressStatus", "In Progress")
                .field("completedStatus", "Completed")
                .longText("statusColors", "Status colors")
                .collection("vulnerabilitySlas", "Vulnerability SLAs", SettingsActivityDescriptors::sla)
                .collection("remediationStages", "Remediation Stages", RemediationStage::getName)
                .collection("vulnerabilityStatuses", "Vulnerability Statuses")
                .field("allowSelfPeerReview", "Allow reviewing your own submissions")
                .field("allowRetestEvidenceEditAfterReport", "Allow editing retest evidence after a retest report")
                .ignore("defaultWorkflow", "createdAt", "updatedAt")
                .build();
    }

    private static String sla(VulnerabilitySla sla) {
        return sla.getSeverity() + ": past due after " + sla.getPastDueDays() + " days, warn "
                + sla.getWarningDays() + " days before";
    }
}
