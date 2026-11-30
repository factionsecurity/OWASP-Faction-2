package com.faction.clientportal.audit;

import com.faction.clientportal.model.AiPromptTemplate;
import com.faction.clientportal.model.ApiKey;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationConnection;
import com.faction.clientportal.model.AssessmentChecklist;
import com.faction.clientportal.model.AssessmentSurvey;
import com.faction.clientportal.model.AssessmentType;
import com.faction.clientportal.model.Campaign;
import com.faction.clientportal.model.ChecklistTemplate;
import com.faction.clientportal.model.ContentTemplate;
import com.faction.clientportal.model.DefaultVulnerability;
import com.faction.clientportal.model.Extension;
import com.faction.clientportal.model.InlineImage;
import com.faction.clientportal.model.NotebookNode;
import com.faction.clientportal.model.Organization;
import com.faction.clientportal.model.PeerReview;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.model.Retest;
import com.faction.clientportal.model.SubOrganization;
import com.faction.clientportal.model.SurveyTemplate;
import com.faction.clientportal.model.Team;
import com.faction.clientportal.model.VulnerabilityCategory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Records the activity log names, and says where they sit, without showing any of their values:
 * each descriptor here is {@linkplain ActivityRecordDescriptor.Builder#namingOnly() naming-only}.
 * Record types are the words the screens use, singular and lower case, and the fixed default words
 * for organizations and sub-organizations — never the install's renamed terminology, so stored rows
 * do not change meaning when the terminology does. Records shown field by field are in
 * {@link CoreActivityDescriptors} and {@link SettingsActivityDescriptors}.
 */
@Configuration
public class NamingActivityDescriptors {

    @Bean
    ActivityRecordDescriptor<Organization> organizationActivity() {
        return ActivityRecordDescriptor.of(Organization.class, "organization").namingOnly()
                .name(Organization::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<SubOrganization> subOrganizationActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(SubOrganization.class, "sub-organization").namingOnly()
                .name(SubOrganization::getName)
                .context(sub -> names.organization(sub.getOrganizationId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<Application> applicationActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(Application.class, "application").namingOnly()
                .name(Application::getName)
                .context(app -> names.organization(app.getOrganizationId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<ApplicationConnection> applicationConnectionActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(ApplicationConnection.class, "application connection").namingOnly()
                .nameLater(connection -> names.application(connection.getSourceApplicationId()) + " → "
                        + names.application(connection.getTargetApplicationId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<Team> teamActivity() {
        return ActivityRecordDescriptor.of(Team.class, "team").namingOnly().name(Team::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<Campaign> campaignActivity() {
        return ActivityRecordDescriptor.of(Campaign.class, "campaign").namingOnly().name(Campaign::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<Retest> retestActivity(ActivityNames names) {
        // A retest has no name of its own: it is the retest for a vulnerability.
        return ActivityRecordDescriptor.of(Retest.class, "retest").namingOnly()
                .nameLater(retest -> names.vulnerability(retest.getVulnerabilityId()))
                .namePrefix("for")
                .context(retest -> names.applicationAndAssessment(retest.getAssessmentId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<PeerReview> peerReviewActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(PeerReview.class, "peer review").namingOnly()
                .nameLater(review -> names.assessment(review.getAssessmentId()))
                .namePrefix("for")
                .context(review -> names.applicationOfAssessment(review.getAssessmentId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AssessmentChecklist> assessmentChecklistActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(AssessmentChecklist.class, "checklist").namingOnly()
                .name(AssessmentChecklist::getTemplateName)
                .context(checklist -> names.applicationAndAssessment(checklist.getAssessmentId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AssessmentSurvey> assessmentSurveyActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(AssessmentSurvey.class, "survey").namingOnly()
                .name(AssessmentSurvey::getTemplateName)
                .context(survey -> names.applicationAndAssessment(survey.getAssessmentId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<InlineImage> inlineImageActivity(ActivityNames names) {
        // The file's name only; its contents never reach the log.
        return ActivityRecordDescriptor.of(InlineImage.class, "image").namingOnly()
                .name(InlineImage::getOriginalFileName)
                .context(image -> names.applicationAndAssessment(image.getAssessmentId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<NotebookNode> notebookNodeActivity(ActivityNames names) {
        return ActivityRecordDescriptor.of(NotebookNode.class, "note").namingOnly()
                .name(NotebookNode::getTitle)
                .context(node -> names.application(node.getApplicationId()))
                .build();
    }

    @Bean
    ActivityRecordDescriptor<ReportTemplate> reportTemplateActivity() {
        return ActivityRecordDescriptor.of(ReportTemplate.class, "report template").namingOnly()
                .name(ReportTemplate::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<ContentTemplate> contentTemplateActivity() {
        return ActivityRecordDescriptor.of(ContentTemplate.class, "content template").namingOnly()
                .name(ContentTemplate::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<ChecklistTemplate> checklistTemplateActivity() {
        return ActivityRecordDescriptor.of(ChecklistTemplate.class, "checklist template").namingOnly()
                .name(ChecklistTemplate::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<SurveyTemplate> surveyTemplateActivity() {
        return ActivityRecordDescriptor.of(SurveyTemplate.class, "survey template").namingOnly()
                .name(SurveyTemplate::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<AssessmentType> assessmentTypeActivity() {
        return ActivityRecordDescriptor.of(AssessmentType.class, "assessment type").namingOnly()
                .name(AssessmentType::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<VulnerabilityCategory> vulnerabilityCategoryActivity() {
        return ActivityRecordDescriptor.of(VulnerabilityCategory.class, "vulnerability category").namingOnly()
                .name(VulnerabilityCategory::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<DefaultVulnerability> defaultVulnerabilityActivity() {
        return ActivityRecordDescriptor.of(DefaultVulnerability.class, "default vulnerability").namingOnly()
                .name(DefaultVulnerability::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<ApiKey> apiKeyActivity() {
        // Its name only: the key is never stored, and its hash is declared secret to say so.
        return ActivityRecordDescriptor.of(ApiKey.class, "API key").namingOnly()
                .name(ApiKey::getName)
                .secret("tokenHash", "Key")
                .build();
    }

    @Bean
    ActivityRecordDescriptor<AiPromptTemplate> aiPromptActivity() {
        return ActivityRecordDescriptor.of(AiPromptTemplate.class, "AI prompt").namingOnly()
                .name(AiPromptTemplate::getName).build();
    }

    @Bean
    ActivityRecordDescriptor<Extension> extensionActivity() {
        return ActivityRecordDescriptor.of(Extension.class, "extension").namingOnly()
                .name(Extension::getName).build();
    }
}
