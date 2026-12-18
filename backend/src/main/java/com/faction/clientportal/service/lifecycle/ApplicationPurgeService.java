package com.faction.clientportal.service.lifecycle;

import com.faction.clientportal.audit.UserAccessLog;
import com.faction.clientportal.audit.UserActivityLog;
import com.faction.clientportal.model.Application;
import com.faction.clientportal.model.ApplicationConnection;
import com.faction.clientportal.model.ApplicationSurvey;
import com.faction.clientportal.model.Assessment;
import com.faction.clientportal.model.AssessmentChecklist;
import com.faction.clientportal.model.AssessmentFile;
import com.faction.clientportal.model.AssessmentSurveyRequest;
import com.faction.clientportal.model.EmailReplyToken;
import com.faction.clientportal.model.InlineImage;
import com.faction.clientportal.model.InlineImageRef;
import com.faction.clientportal.model.MentionQueue;
import com.faction.clientportal.model.MentionTargetType;
import com.faction.clientportal.model.NotebookAttachment;
import com.faction.clientportal.model.NotebookNode;
import com.faction.clientportal.model.Notification;
import com.faction.clientportal.model.PeerReview;
import com.faction.clientportal.model.ReportDocument;
import com.faction.clientportal.model.ReportTemplate;
import com.faction.clientportal.model.Retest;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.model.VulnerabilityStageCompletion;
import com.faction.clientportal.service.StorageService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Permanently deletes an application and everything under it: assessments, findings, retests,
 * notebooks, surveys, connections, report documents, inline images and the stored objects behind
 * them, plus queued mentions, reply tokens and notifications that point at them. Soft-deleted rows
 * are included. The activity and access logs, report templates and library images are kept.
 *
 * <p>Order: collect ids, collect storage keys from the rows, delete the stored objects, then
 * delete every row in one transaction. If the row delete fails, a later call re-collects keys from
 * the rows still present; objects already gone are skipped, so the purge is safe to repeat.
 *
 * <p>There are no database foreign keys between these tables; each child table is deleted
 * explicitly. Modules with their own rows plug in through {@link ApplicationPurgeParticipant}.
 */
@Slf4j
@Service
public class ApplicationPurgeService {

    /** Entities deliberately left alone by the purge, with the reason. */
    public static final Map<Class<?>, String> EXCLUDED;

    static {
        Map<Class<?>, String> excluded = new LinkedHashMap<>();
        excluded.put(UserActivityLog.class, "Audit log: kept after the records it describes are deleted");
        excluded.put(UserAccessLog.class, "Audit log: kept after the records it describes are deleted");
        excluded.put(ReportTemplate.class, "Shared across applications; assessments only point at it");
        EXCLUDED = Map.copyOf(excluded);
    }

    /** Entity classes the purge itself deletes. */
    private static final Set<Class<?>> CORE_HANDLED = Set.of(
            Application.class, Assessment.class, Vulnerability.class, Retest.class, NotebookNode.class,
            ApplicationSurvey.class, AssessmentSurveyRequest.class, ApplicationConnection.class,
            VulnerabilityStageCompletion.class, ReportDocument.class, InlineImage.class, InlineImageRef.class,
            AssessmentChecklist.class, PeerReview.class, Notification.class, MentionQueue.class,
            EmailReplyToken.class);

    /** Stored objects that are shared and must never be deleted with an application. */
    private static final List<String> PROTECTED_KEY_PREFIXES = List.of("inline-images/library/", "report-templates/");

    /** Library images belong to templates, never to an assessment. */
    private static final String NOT_LIBRARY =
            "(i.scope is null or i.scope <> com.faction.clientportal.model.InlineImageScope.LIBRARY)";

    /** Keeps {@code IN} lists well under Postgres's bind-parameter limit. */
    private static final int CHUNK = 1000;

    @PersistenceContext
    private EntityManager em;

    private final StorageService storageService;
    private final ObjectProvider<ApplicationPurgeParticipant> participants;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;

    public ApplicationPurgeService(StorageService storageService,
                                   ObjectProvider<ApplicationPurgeParticipant> participants,
                                   PlatformTransactionManager transactionManager) {
        this.storageService = storageService;
        this.participants = participants;
        // Always a fresh transaction: a caller holding one (a scheduled job, say) still gets one
        // application per transaction, committed right after its stored objects are gone.
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTx.setReadOnly(true);
    }

    /**
     * Permanently delete the application and everything under it. Safe to call again after a partial
     * failure. Returns what was deleted, or {@link PurgeResult#NOTHING} when the application is already gone.
     */
    public PurgeResult purge(String applicationId) {
        if (applicationId == null || applicationId.isBlank()) return PurgeResult.NOTHING;

        record Plan(PurgeScope scope, Set<String> keys) {}
        Plan plan = readTx.execute(status -> {
            if (em.find(Application.class, applicationId) == null) return null;
            PurgeScope scope = collectScope(applicationId);
            return new Plan(scope, collectStorageKeys(scope));
        });
        if (plan == null) {
            log.info("Purge: application {} no longer exists, nothing to do", applicationId);
            return PurgeResult.NOTHING;
        }

        // Listing is a network call, so it runs outside the read transaction: no pooled connection
        // is held while waiting on storage. Every regeneration adds an object under the prefix and
        // only the latest is on a row, hence the listing.
        Set<String> keys = new LinkedHashSet<>(plan.keys());
        for (String assessmentId : plan.scope().assessmentIds()) {
            keys.addAll(storageService.listKeys("reports/" + assessmentId + "/"));
        }
        keys.removeIf(ApplicationPurgeService::isProtectedKey);

        for (String key : keys) {
            storageService.deleteObject(key);
        }

        // The scope is collected again inside the write transaction, so rows added since the read
        // are deleted too (at worst one of their stored objects is left behind, never a row).
        PurgeScope deleted = tx.execute(status -> {
            if (em.find(Application.class, applicationId) == null) return null;
            PurgeScope scope = collectScope(applicationId);
            deleteRows(scope);
            return scope;
        });
        if (deleted == null) return PurgeResult.NOTHING;
        log.info("Purged application {}: {} assessments, {} findings, {} retests, {} notebook nodes, {} stored objects",
                applicationId, deleted.assessmentIds().size(), deleted.vulnerabilityIds().size(),
                deleted.retestIds().size(), deleted.notebookNodeIds().size(), keys.size());
        return new PurgeResult(deleted.assessmentIds().size(), deleted.vulnerabilityIds().size(),
                deleted.retestIds().size(), deleted.notebookNodeIds().size(), keys.size());
    }

    /** Entity classes core's purge handles plus every participant's, and the explicit exclusions. */
    public Set<Class<?>> handledEntities() {
        Set<Class<?>> handled = new HashSet<>(CORE_HANDLED);
        participants.orderedStream().forEach(p -> handled.addAll(p.handles()));
        return handled;
    }

    // ── Step 1: ids ───────────────────────────────────────────────────────────

    private PurgeScope collectScope(String applicationId) {
        Set<String> assessmentIds = new LinkedHashSet<>(em.createQuery(
                        "select a.id from Assessment a where a.applicationId = :app", String.class)
                .setParameter("app", applicationId).getResultList());

        Set<String> vulnerabilityIds = selectIn(
                "select v.id from Vulnerability v where v.assessmentId in :ids", assessmentIds);

        Set<String> retestIds = new LinkedHashSet<>(em.createQuery(
                        "select r.id from Retest r where r.applicationId = :app", String.class)
                .setParameter("app", applicationId).getResultList());
        retestIds.addAll(selectIn("select r.id from Retest r where r.assessmentId in :ids", assessmentIds));
        retestIds.addAll(selectIn("select r.id from Retest r where r.vulnerabilityId in :ids", vulnerabilityIds));

        Set<String> nodeIds = new LinkedHashSet<>(em.createQuery(
                        "select n.id from NotebookNode n where n.applicationId = :app", String.class)
                .setParameter("app", applicationId).getResultList());
        nodeIds.addAll(selectIn("select n.id from NotebookNode n where n.assessmentId in :ids", assessmentIds));
        // Children of those nodes, in case any was filed without the application id.
        Set<String> frontier = new LinkedHashSet<>(nodeIds);
        while (!frontier.isEmpty()) {
            Set<String> children = selectIn("select n.id from NotebookNode n where n.parentId in :ids", frontier);
            children.removeAll(nodeIds);
            nodeIds.addAll(children);
            frontier = children;
        }

        return new PurgeScope(applicationId, assessmentIds, vulnerabilityIds, retestIds, nodeIds);
    }

    // ── Step 2: storage keys ──────────────────────────────────────────────────

    private Set<String> collectStorageKeys(PurgeScope scope) {
        Set<String> keys = new LinkedHashSet<>();
        Set<String> templateKeys = new HashSet<>();

        forChunks(scope.assessmentIds(), chunk -> {
            for (Assessment a : em.createQuery("select a from Assessment a where a.id in :ids", Assessment.class)
                    .setParameter("ids", chunk).getResultList()) {
                if (a.getTemplateFileId() != null) templateKeys.add(a.getTemplateFileId());
                addFiles(keys, a.getAttachments());
                addKey(keys, a.getGeneratedReportFileId());
            }
            for (ReportDocument d : em.createQuery(
                            "select d from ReportDocument d where d.assessmentId in :ids", ReportDocument.class)
                    .setParameter("ids", chunk).getResultList()) {
                addKey(keys, d.getFileId());
            }
            for (InlineImage i : em.createQuery(
                            "select i from InlineImage i where i.assessmentId in :ids and " + NOT_LIBRARY, InlineImage.class)
                    .setParameter("ids", chunk).getResultList()) {
                addKey(keys, i.getStorageKey());
            }
        });
        forChunks(scope.vulnerabilityIds(), chunk -> {
            for (Vulnerability v : em.createQuery("select v from Vulnerability v where v.id in :ids", Vulnerability.class)
                    .setParameter("ids", chunk).getResultList()) {
                addFiles(keys, v.getExceptionFiles());
            }
        });

        forChunks(scope.notebookNodeIds(), chunk -> {
            for (NotebookNode n : em.createQuery("select n from NotebookNode n where n.id in :ids", NotebookNode.class)
                    .setParameter("ids", chunk).getResultList()) {
                if (n.getAttachments() == null) continue;
                for (NotebookAttachment att : n.getAttachments()) {
                    if (att != null) addKey(keys, att.getStorageKey());
                }
            }
        });

        keys.removeAll(templateKeys);
        keys.removeIf(ApplicationPurgeService::isProtectedKey);
        return keys;
    }

    private static void addFiles(Set<String> keys, List<AssessmentFile> files) {
        if (files == null) return;
        for (AssessmentFile f : files) {
            if (f != null) addKey(keys, f.getStorageKey());
        }
    }

    private static void addKey(Set<String> keys, String key) {
        if (key != null && !key.isBlank()) keys.add(key);
    }

    private static boolean isProtectedKey(String key) {
        return PROTECTED_KEY_PREFIXES.stream().anyMatch(key::startsWith);
    }

    // ── Step 4: rows ──────────────────────────────────────────────────────────

    private void deleteRows(PurgeScope scope) {
        String app = scope.applicationId();
        Set<String> assessments = scope.assessmentIds();
        Set<String> vulns = scope.vulnerabilityIds();
        Set<String> nodes = scope.notebookNodeIds();

        // Copies of content keyed by id: notifications, queued mentions, reply tokens.
        deleteByTarget("Notification", MentionTargetType.APPLICATION, Set.of(app));
        deleteByTarget("Notification", MentionTargetType.VULNERABILITY, vulns);
        deleteByTarget("Notification", MentionTargetType.NOTEBOOK, nodes);
        deleteByTarget("MentionQueue", MentionTargetType.APPLICATION, Set.of(app));
        deleteByTarget("MentionQueue", MentionTargetType.VULNERABILITY, vulns);
        deleteByTarget("MentionQueue", MentionTargetType.NOTEBOOK, nodes);
        deleteIn("delete from MentionQueue m where m.assessmentId in :ids", assessments);
        deleteByTarget("EmailReplyToken", MentionTargetType.APPLICATION, Set.of(app));
        deleteByTarget("EmailReplyToken", MentionTargetType.VULNERABILITY, vulns);
        deleteByTarget("EmailReplyToken", MentionTargetType.NOTEBOOK, nodes);
        deleteIn("delete from EmailReplyToken t where t.assessmentId in :ids", assessments);

        // Inline images filed under the assessments, and every reference to them or from the notebook.
        Set<String> imageIds = selectIn("select i.id from InlineImage i where i.assessmentId in :ids and " + NOT_LIBRARY, assessments);
        deleteIn("delete from InlineImageRef r where r.imageId in :ids", imageIds);
        deleteIn("delete from InlineImageRef r where r.assessmentId in :ids", assessments);
        Set<String> noteFields = new LinkedHashSet<>();
        for (String nodeId : nodes) noteFields.add("notebook/" + nodeId + "/content");
        deleteIn("delete from InlineImageRef r where r.fieldId in :ids", noteFields);
        deleteIn("delete from InlineImage i where i.id in :ids", imageIds);

        // Findings and their children.
        deleteIn("delete from VulnerabilityStageCompletion s where s.vulnerabilityId in :ids", vulns);
        deleteIn("delete from Retest r where r.id in :ids", scope.retestIds());
        updateIn("update Vulnerability v set v.carriedForwardFromId = null where v.carriedForwardFromId in :ids", vulns);
        deleteIn("delete from Vulnerability v where v.id in :ids", vulns);

        // Assessment children.
        deleteIn("delete from ReportDocument d where d.assessmentId in :ids", assessments);
        deleteIn("delete from AssessmentChecklist c where c.assessmentId in :ids", assessments);
        deleteIn("delete from PeerReview p where p.assessmentId in :ids", assessments);
        deleteIn("delete from AssessmentSurveyRequest r where r.assessmentId in :ids", assessments);

        // Application children.
        Set<String> surveyIds = new LinkedHashSet<>(em.createQuery(
                        "select s.id from ApplicationSurvey s where s.applicationId = :app", String.class)
                .setParameter("app", app).getResultList());
        deleteIn("delete from AssessmentSurveyRequest r where r.applicationSurveyId in :ids", surveyIds);
        deleteIn("delete from ApplicationSurvey s where s.id in :ids", surveyIds);
        em.createQuery("delete from ApplicationConnection c "
                        + "where c.sourceApplicationId = :app or c.targetApplicationId = :app")
                .setParameter("app", app).executeUpdate();
        deleteIn("delete from NotebookNode n where n.id in :ids", nodes);

        updateIn("update Assessment a set a.autoScheduledSuccessorId = null where a.autoScheduledSuccessorId in :ids",
                assessments);
        deleteIn("delete from Assessment a where a.id in :ids", assessments);

        participants.orderedStream().forEach(p -> p.purge(scope));

        em.createQuery("delete from Application a where a.id = :app").setParameter("app", app).executeUpdate();
    }

    private void deleteByTarget(String entity, MentionTargetType type, Set<String> ids) {
        forChunks(ids, chunk -> em.createQuery(
                        "delete from " + entity + " e where e.targetType = :type and e.targetId in :ids")
                .setParameter("type", type).setParameter("ids", chunk).executeUpdate());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Set<String> selectIn(String jpql, Set<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        forChunks(ids, chunk -> out.addAll(em.createQuery(jpql, String.class)
                .setParameter("ids", chunk).getResultList()));
        return out;
    }

    private void deleteIn(String jpql, Set<String> ids) {
        updateIn(jpql, ids);
    }

    private void updateIn(String jpql, Set<String> ids) {
        forChunks(ids, chunk -> em.createQuery(jpql).setParameter("ids", chunk).executeUpdate());
    }

    private static void forChunks(Collection<String> ids, Consumer<List<String>> action) {
        if (ids.isEmpty()) return;
        List<String> all = new ArrayList<>(ids);
        for (int i = 0; i < all.size(); i += CHUNK) {
            action.accept(all.subList(i, Math.min(all.size(), i + CHUNK)));
        }
    }
}
