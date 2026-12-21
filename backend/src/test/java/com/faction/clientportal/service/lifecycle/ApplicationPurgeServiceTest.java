package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.audit.UserActivityLog;
import com.faction.clientportal.audit.UserActivityLogRepository;
import com.faction.clientportal.config.TestContainersConfig;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationConnection;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentChecklist;
import com.faction.clientportal.model.AssessmentFile;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.ConnectionType;
import com.faction.clientportal.model.EmailReplyToken;
import com.faction.clientportal.model.InlineImage;
import com.faction.clientportal.model.InlineImageRef;
import com.faction.clientportal.model.InlineImageScope;
import com.faction.clientportal.model.MentionQueue;
import com.faction.clientportal.model.MentionTargetType;
import com.faction.clientportal.model.NotebookAttachment;
import com.faction.clientportal.model.NotebookNode;
import com.faction.clientportal.model.Notification;
import com.faction.clientportal.model.PeerReview;
import com.faction.clientportal.model.ReportDocument;
import com.faction.clientportal.model.ReportDocumentStatus;
import com.faction.clientportal.model.ReportDocumentType;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.model.Retest;
import com.faction.clientportal.model.SurveyStatus;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityComment;
import com.faction.clientportal.model.VulnerabilityStageCompletion;
import com.faction.clientportal.repository.ApplicationConnectionRepository;
import com.faction.clientportal.repository.ApplicationRepository;
import com.faction.clientportal.repository.ApplicationSurveyRepository;
import com.faction.clientportal.repository.AssessmentChecklistRepository;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.AssessmentSurveyRequestRepository;
import com.faction.clientportal.repository.EmailReplyTokenRepository;
import com.faction.clientportal.repository.InlineImageRefRepository;
import com.faction.clientportal.repository.InlineImageRepository;
import com.faction.clientportal.repository.MentionQueueRepository;
import com.faction.clientportal.repository.NotebookNodeRepository;
import com.faction.clientportal.repository.NotificationRepository;
import com.faction.clientportal.repository.PeerReviewRepository;
import com.faction.clientportal.repository.ReportDocumentRepository;
import com.faction.clientportal.repository.ReportTemplateRepository;
import com.faction.clientportal.repository.RetestRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import com.faction.clientportal.repository.VulnerabilityStageCompletionRepository;
import com.faction.clientportal.service.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The full application purge, against real Postgres rows and real MinIO objects. */
@SpringBootTest
@ActiveProfiles("test")
@Import(ApplicationPurgeServiceTest.Beans.class)
class ApplicationPurgeServiceTest extends TestContainersConfig {

    /** Records every scope it is handed; can be armed to fail once, after storage is cleaned. */
    static class RecordingParticipant implements ApplicationPurgeParticipant {
        final List<PurgeScope> scopes = new CopyOnWriteArrayList<>();
        final AtomicBoolean failOnce = new AtomicBoolean(false);

        @Override
        public void purge(PurgeScope scope) {
            scopes.add(scope);
            if (failOnce.compareAndSet(true, false)) {
                throw new IllegalStateException("simulated participant failure");
            }
        }

        @Override
        public Set<Class<?>> handles() {
            return Set.of();
        }
    }

    @TestConfiguration
    static class Beans {
        @Bean
        RecordingParticipant recordingParticipant() {
            return new RecordingParticipant();
        }
    }

    @Autowired ApplicationPurgeService purgeService;
    @Autowired RecordingParticipant participant;
    @Autowired StorageService storage;
    @Autowired ApplicationRepository applications;
    @Autowired AssessmentRepository assessments;
    @Autowired VulnerabilityRepository vulnerabilities;
    @Autowired VulnerabilityStageCompletionRepository stageCompletions;
    @Autowired RetestRepository retests;
    @Autowired NotebookNodeRepository notebookNodes;
    @Autowired ApplicationSurveyRepository surveys;
    @Autowired AssessmentSurveyRequestRepository surveyRequests;
    @Autowired AssessmentChecklistRepository checklists;
    @Autowired PeerReviewRepository peerReviews;
    @Autowired ReportDocumentRepository reportDocuments;
    @Autowired InlineImageRepository inlineImages;
    @Autowired InlineImageRefRepository inlineImageRefs;
    @Autowired ApplicationConnectionRepository connections;
    @Autowired NotificationRepository notifications;
    @Autowired MentionQueueRepository mentionQueue;
    @Autowired EmailReplyTokenRepository replyTokens;
    @Autowired UserActivityLogRepository activityLog;
    @Autowired ReportTemplateRepository reportTemplates;
    @Autowired PlatformTransactionManager transactionManager;

    @BeforeEach
    void reset() {
        participant.scopes.clear();
        participant.failOnce.set(false);
    }

    /** Every id and stored key seeded for one application. */
    record Seed(String appId, String assessmentId, String deletedAssessmentId, String vulnId, String deletedVulnId,
                String stageCompletionId, String retestId, String rootNodeId, String childNodeId,
                String surveyId, String surveyRequestId, String checklistId, String peerReviewId,
                String reportDocId, String imageId, String imageRefId, String noteImageRefId,
                String outgoingConnectionId, String incomingConnectionId, String appNotificationId,
                String vulnNotificationId, String noteNotificationId, String mentionId, String replyTokenId,
                String activityLogId, List<String> keys) {}

    private Seed seedApplication(String otherAppId) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Application app = applications.save(Application.builder().name("Purge app " + tag).build());
        String appId = app.getId();

        String attachmentKey = put("purge-" + tag + "/attach/file.txt");
        Assessment assessment = assessments.save(Assessment.builder()
                .name("Assessment " + tag).applicationId(appId)
                .attachments(new java.util.ArrayList<>(List.of(AssessmentFile.builder()
                        .id(UUID.randomUUID().toString()).fileName("file.txt").storageKey(attachmentKey).build())))
                .build());
        String aId = assessment.getId();
        Assessment deletedAssessment = assessments.save(Assessment.builder()
                .name("Deleted " + tag).applicationId(appId).deletedAt(LocalDateTime.now()).build());

        String report1 = put("reports/" + aId + "/report-1.docx");
        String report2 = put("reports/" + aId + "/report-2.pdf");
        assessment.setGeneratedReportFileId(report1);
        assessments.save(assessment);

        String exceptionKey = put(aId + "/exceptions/x/" + tag + "/why.pdf");
        Vulnerability vuln = vulnerabilities.save(Vulnerability.builder()
                .name("Finding " + tag).assessmentId(aId)
                .comments(new java.util.ArrayList<>(List.of(VulnerabilityComment.builder()
                        .id(UUID.randomUUID().toString()).content("a comment").build())))
                .exceptionFiles(new java.util.ArrayList<>(List.of(AssessmentFile.builder()
                        .id(UUID.randomUUID().toString()).fileName("why.pdf").storageKey(exceptionKey).build())))
                .build());
        Vulnerability deletedVuln = vulnerabilities.save(Vulnerability.builder()
                .name("Deleted finding " + tag).assessmentId(deletedAssessment.getId())
                .deletedAt(LocalDateTime.now()).build());

        VulnerabilityStageCompletion stage = stageCompletions.save(VulnerabilityStageCompletion.builder()
                .id(UUID.randomUUID().toString()).vulnerabilityId(vuln.getId()).stageId("stage")
                .completedAt(LocalDateTime.now()).build());
        Retest retest = retests.save(Retest.builder()
                .vulnerabilityId(vuln.getId()).assessmentId(aId).applicationId(appId).build());

        String noteKey = put("notebooks/" + tag + "/f/note.txt");
        NotebookNode root = notebookNodes.save(NotebookNode.builder()
                .applicationId(appId).assessmentId(aId).title("Root " + tag)
                .attachments(new java.util.ArrayList<>(List.of(NotebookAttachment.builder()
                        .id(UUID.randomUUID().toString()).fileName("note.txt").storageKey(noteKey).build())))
                .build());
        // A child without the application id, reached only through the tree.
        NotebookNode child = notebookNodes.save(NotebookNode.builder()
                .parentId(root.getId()).title("Child " + tag).build());

        ApplicationSurvey survey = surveys.save(ApplicationSurvey.builder()
                .applicationId(appId).templateId("tmpl-" + tag).templateName("Survey")
                .status(SurveyStatus.values()[0]).build());
        AssessmentSurveyRequest request = surveyRequests.save(AssessmentSurveyRequest.builder()
                .assessmentId(aId).applicationSurveyId(survey.getId()).build());
        AssessmentChecklist checklist = checklists.save(AssessmentChecklist.builder()
                .assessmentId(aId).templateId("ck").templateName("Checklist").build());
        PeerReview review = peerReviews.save(PeerReview.builder().assessmentId(aId).build());

        ReportDocument doc = reportDocuments.save(ReportDocument.builder()
                .assessmentId(aId).docType(ReportDocumentType.PDF).status(ReportDocumentStatus.COMPLETED)
                .fileId(report2).build());

        String imageId = UUID.randomUUID().toString().replace("-", "");
        String imageKey = put("inline-images/" + aId + "/" + imageId + "/shot.png");
        inlineImages.save(InlineImage.builder().id(imageId).assessmentId(aId).storageKey(imageKey).build());
        InlineImageRef ref = inlineImageRefs.save(InlineImageRef.builder()
                .imageId(imageId).assessmentId(aId).fieldId("summary").build());
        InlineImageRef noteRef = inlineImageRefs.save(InlineImageRef.builder()
                .imageId("elsewhere-" + tag).fieldId("notebook/" + root.getId() + "/content").build());

        ApplicationConnection out = connections.save(ApplicationConnection.builder()
                .sourceApplicationId(appId).targetApplicationId(otherAppId).type(ConnectionType.DEPENDS_ON).build());
        ApplicationConnection in = connections.save(ApplicationConnection.builder()
                .sourceApplicationId(otherAppId).targetApplicationId(appId).type(ConnectionType.USES_API)
                .deletedAt(LocalDateTime.now()).build());

        Notification appNote = notifications.save(Notification.builder().username("u").title("t")
                .targetType(MentionTargetType.APPLICATION).targetId(appId).build());
        Notification vulnNote = notifications.save(Notification.builder().username("u").title("t")
                .targetType(MentionTargetType.VULNERABILITY).targetId(vuln.getId()).build());
        Notification nodeNote = notifications.save(Notification.builder().username("u").title("t")
                .targetType(MentionTargetType.NOTEBOOK).targetId(child.getId()).build());
        MentionQueue mention = mentionQueue.save(MentionQueue.builder().mentionedUsername("u")
                .targetType(MentionTargetType.VULNERABILITY).targetId(vuln.getId()).assessmentId(aId).build());
        EmailReplyToken token = replyTokens.save(EmailReplyToken.builder()
                .id(UUID.randomUUID().toString()).targetType(MentionTargetType.APPLICATION).targetId(appId)
                .recipientUsername("u").build());

        UserActivityLog logRow = activityLog.save(UserActivityLog.builder()
                .createdAt(LocalDateTime.now()).verb("UPDATE").recordType("Application").recordId(appId).build());

        return new Seed(appId, aId, deletedAssessment.getId(), vuln.getId(), deletedVuln.getId(), stage.getId(),
                retest.getId(), root.getId(), child.getId(), survey.getId(), request.getId(), checklist.getId(),
                review.getId(), doc.getId(), imageId, ref.getId(), noteRef.getId(), out.getId(), in.getId(),
                appNote.getId(), vulnNote.getId(), nodeNote.getId(), mention.getId(), token.getId(), logRow.getId(),
                List.of(attachmentKey, report1, report2, exceptionKey, noteKey, imageKey));
    }

    private String otherApp() {
        return applications.save(Application.builder().name("Other " + UUID.randomUUID()).build()).getId();
    }

    private String put(String key) {
        storage.uploadBytes(key, "x".getBytes(StandardCharsets.UTF_8), "text/plain");
        return key;
    }

    private boolean stored(String key) {
        return storage.listKeys(key).contains(key);
    }

    private void assertAllRowsGone(Seed s) {
        assertThat(applications.existsById(s.appId())).isFalse();
        assertThat(assessments.existsById(s.assessmentId())).isFalse();
        assertThat(assessments.existsById(s.deletedAssessmentId())).isFalse();
        assertThat(vulnerabilities.existsById(s.vulnId())).isFalse();
        assertThat(vulnerabilities.existsById(s.deletedVulnId())).isFalse();
        assertThat(stageCompletions.existsById(s.stageCompletionId())).isFalse();
        assertThat(retests.existsById(s.retestId())).isFalse();
        assertThat(notebookNodes.existsById(s.rootNodeId())).isFalse();
        assertThat(notebookNodes.existsById(s.childNodeId())).isFalse();
        assertThat(surveys.existsById(s.surveyId())).isFalse();
        assertThat(surveyRequests.existsById(s.surveyRequestId())).isFalse();
        assertThat(checklists.existsById(s.checklistId())).isFalse();
        assertThat(peerReviews.existsById(s.peerReviewId())).isFalse();
        assertThat(reportDocuments.existsById(s.reportDocId())).isFalse();
        assertThat(inlineImages.existsById(s.imageId())).isFalse();
        assertThat(inlineImageRefs.existsById(s.imageRefId())).isFalse();
        assertThat(inlineImageRefs.existsById(s.noteImageRefId())).isFalse();
        assertThat(connections.existsById(s.outgoingConnectionId())).isFalse();
        assertThat(connections.existsById(s.incomingConnectionId())).isFalse();
        assertThat(notifications.existsById(s.appNotificationId())).isFalse();
        assertThat(notifications.existsById(s.vulnNotificationId())).isFalse();
        assertThat(notifications.existsById(s.noteNotificationId())).isFalse();
        assertThat(mentionQueue.existsById(s.mentionId())).isFalse();
        assertThat(replyTokens.existsById(s.replyTokenId())).isFalse();
    }

    private void assertAllRowsPresent(Seed s) {
        assertThat(applications.existsById(s.appId())).isTrue();
        assertThat(assessments.existsById(s.assessmentId())).isTrue();
        assertThat(assessments.existsById(s.deletedAssessmentId())).isTrue();
        assertThat(vulnerabilities.existsById(s.vulnId())).isTrue();
        assertThat(vulnerabilities.existsById(s.deletedVulnId())).isTrue();
        assertThat(stageCompletions.existsById(s.stageCompletionId())).isTrue();
        assertThat(retests.existsById(s.retestId())).isTrue();
        assertThat(notebookNodes.existsById(s.rootNodeId())).isTrue();
        assertThat(notebookNodes.existsById(s.childNodeId())).isTrue();
        assertThat(surveys.existsById(s.surveyId())).isTrue();
        assertThat(surveyRequests.existsById(s.surveyRequestId())).isTrue();
        assertThat(checklists.existsById(s.checklistId())).isTrue();
        assertThat(peerReviews.existsById(s.peerReviewId())).isTrue();
        assertThat(reportDocuments.existsById(s.reportDocId())).isTrue();
        assertThat(inlineImages.existsById(s.imageId())).isTrue();
        assertThat(inlineImageRefs.existsById(s.imageRefId())).isTrue();
        assertThat(inlineImageRefs.existsById(s.noteImageRefId())).isTrue();
        assertThat(notifications.existsById(s.appNotificationId())).isTrue();
        assertThat(notifications.existsById(s.vulnNotificationId())).isTrue();
        assertThat(notifications.existsById(s.noteNotificationId())).isTrue();
        assertThat(mentionQueue.existsById(s.mentionId())).isTrue();
        assertThat(replyTokens.existsById(s.replyTokenId())).isTrue();
        assertThat(s.keys()).allMatch(this::stored);
    }

    @Test
    void purgeRemovesApplicationAndAllChildren() {
        String other = otherApp();
        Seed s = seedApplication(other);

        purgeService.purge(s.appId());

        assertAllRowsGone(s);
        assertThat(activityLog.existsById(s.activityLogId())).as("activity log is kept").isTrue();
        assertThat(applications.existsById(other)).isTrue();
    }

    @Test
    void purgeDeletesStoredObjects() {
        Seed s = seedApplication(otherApp());
        assertThat(s.keys()).allMatch(this::stored);
        // A regenerated report no row points at any more.
        String orphanReport = put("reports/" + s.assessmentId() + "/report-0.docx");

        purgeService.purge(s.appId());

        assertThat(s.keys()).noneMatch(this::stored);
        assertThat(stored(orphanReport)).isFalse();
        assertThat(storage.listKeys("reports/" + s.assessmentId() + "/")).isEmpty();
    }

    @Test
    void purgeKeepsOtherApplicationsData() {
        String other = otherApp();
        Seed doomed = seedApplication(other);
        Seed kept = seedApplication(other);

        purgeService.purge(doomed.appId());

        assertAllRowsGone(doomed);
        assertAllRowsPresent(kept);
    }

    @Test
    void purgeKeepsTemplatesAndLibraryImages() {
        Seed s = seedApplication(otherApp());
        String tag = UUID.randomUUID().toString().substring(0, 8);

        String templateKey = put("report-templates/" + tag + "/template.docx");
        ReportTemplate template = reportTemplates.save(ReportTemplate.builder()
                .name("Purge template " + tag).templateFileId(templateKey).build());
        Assessment assessment = assessments.findById(s.assessmentId()).orElseThrow();
        assessment.setTemplateFileId(templateKey);
        assessment.setReportTemplateId(template.getId());
        assessments.save(assessment);

        String libraryId = UUID.randomUUID().toString().replace("-", "");
        String libraryKey = put("inline-images/library/" + libraryId + "/logo.png");
        // Filed against the purged assessment on purpose: the library scope alone must protect it.
        inlineImages.save(InlineImage.builder().id(libraryId).scope(InlineImageScope.LIBRARY)
                .assessmentId(s.assessmentId()).storageKey(libraryKey).build());
        inlineImageRefs.save(InlineImageRef.builder()
                .imageId(libraryId).assessmentId(s.assessmentId()).fieldId("summary").build());

        purgeService.purge(s.appId());

        assertThat(applications.existsById(s.appId())).isFalse();
        assertThat(reportTemplates.existsById(template.getId())).isTrue();
        assertThat(stored(templateKey)).isTrue();
        assertThat(inlineImages.existsById(libraryId)).isTrue();
        assertThat(stored(libraryKey)).isTrue();
    }

    @Test
    void purgeClearsCarriedForwardAndSuccessorPointers() {
        Seed s = seedApplication(otherApp());
        String other = otherApp();
        Assessment outsideAssessment = assessments.save(Assessment.builder()
                .name("Outside").applicationId(other).autoScheduledSuccessorId(s.assessmentId()).build());
        Vulnerability outsideVuln = vulnerabilities.save(Vulnerability.builder()
                .name("Outside finding").assessmentId(outsideAssessment.getId())
                .carriedForwardFromId(s.vulnId()).build());
        Assessment unrelated = assessments.save(Assessment.builder()
                .name("Unrelated").applicationId(other).autoScheduledSuccessorId("someone-else").build());

        purgeService.purge(s.appId());

        assertThat(assessments.findById(outsideAssessment.getId()).orElseThrow().getAutoScheduledSuccessorId()).isNull();
        assertThat(vulnerabilities.findById(outsideVuln.getId()).orElseThrow().getCarriedForwardFromId()).isNull();
        assertThat(assessments.findById(unrelated.getId()).orElseThrow().getAutoScheduledSuccessorId())
                .isEqualTo("someone-else");
    }

    @Test
    void purgeIsSafeToRunTwice() {
        Seed s = seedApplication(otherApp());
        participant.failOnce.set(true);

        assertThatThrownBy(() -> purgeService.purge(s.appId()))
                .hasMessageContaining("simulated participant failure");
        // Storage went first; the row delete rolled back.
        assertThat(s.keys()).noneMatch(this::stored);
        assertThat(applications.existsById(s.appId())).isTrue();
        assertThat(assessments.existsById(s.assessmentId())).isTrue();

        purgeService.purge(s.appId());
        assertAllRowsGone(s);

        // And once more, with nothing left: returns quietly.
        purgeService.purge(s.appId());
    }

    @Test
    void purgeCallsParticipantsWithScope() {
        Seed s = seedApplication(otherApp());

        purgeService.purge(s.appId());

        assertThat(participant.scopes).hasSize(1);
        PurgeScope scope = participant.scopes.get(0);
        assertThat(scope.applicationId()).isEqualTo(s.appId());
        assertThat(scope.assessmentIds()).containsExactlyInAnyOrder(s.assessmentId(), s.deletedAssessmentId());
        assertThat(scope.vulnerabilityIds()).containsExactlyInAnyOrder(s.vulnId(), s.deletedVulnId());
        assertThat(scope.retestIds()).containsExactly(s.retestId());
        assertThat(scope.notebookNodeIds()).containsExactlyInAnyOrder(s.rootNodeId(), s.childNodeId());
    }

    @Test
    void purgeCommitsEvenWhenTheCallersTransactionRollsBack() {
        Seed s = seedApplication(otherApp());

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            purgeService.purge(s.appId());
            status.setRollbackOnly();
        });

        assertAllRowsGone(s);
    }

    @Test
    void purgeOfMissingApplicationReturnsQuietly() {
        purgeService.purge(UUID.randomUUID().toString());
        assertThat(participant.scopes).isEmpty();
    }

    @Test
    void purgeReturnsCounts() {
        Application app = applications.save(Application.builder().name("Counted " + UUID.randomUUID()).build());
        Assessment assessment = assessments.save(Assessment.builder()
                .name("Counted assessment").applicationId(app.getId()).build());
        Vulnerability first = vulnerabilities.save(Vulnerability.builder()
                .name("First").assessmentId(assessment.getId()).build());
        vulnerabilities.save(Vulnerability.builder().name("Second").assessmentId(assessment.getId()).build());
        retests.save(Retest.builder().vulnerabilityId(first.getId()).assessmentId(assessment.getId())
                .applicationId(app.getId()).build());
        String key = put("reports/" + assessment.getId() + "/report-1.docx");

        PurgeResult result = purgeService.purge(app.getId());

        assertThat(result).isEqualTo(new PurgeResult(1, 2, 1, 0, 1));
        assertThat(stored(key)).isFalse();
    }

    @Test
    void purgeOfMissingApplicationReturnsNothing() {
        assertThat(purgeService.purge(UUID.randomUUID().toString())).isEqualTo(PurgeResult.NOTHING);
        assertThat(purgeService.purge(null)).isEqualTo(PurgeResult.NOTHING);
    }
}
