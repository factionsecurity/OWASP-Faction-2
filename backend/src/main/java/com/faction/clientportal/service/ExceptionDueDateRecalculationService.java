package com.faction.clientportal.service;

import com.faction.clientportal.model.AssessmentWorkflow;
import com.faction.clientportal.model.Vulnerability;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.repository.VulnerabilityRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Recalculates the stored SLA dates of every open finding under an exception, after the setting that
 * decides whether an exception extends the due date has changed. Only those findings' dates depend on
 * it. Runs on the caller's thread and in the caller's transaction, so the dates change with the
 * setting; findings are walked in locked keyset batches by id and saved per batch.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExceptionDueDateRecalculationService {

    static final int BATCH_SIZE = 500;

    private final VulnerabilityRepository vulnerabilityRepository;
    private final AssessmentRepository assessmentRepository;
    private final WorkflowCatalogService workflowCatalogService;
    private final SlaService slaService;

    /** Recalculates every open excepted finding's dates under the current setting; returns how many changed. */
    @Transactional
    public int recalculateExceptedFindings() {
        WorkflowCatalog catalog = workflowCatalogService.load();
        int changed = 0;
        String afterId = "";
        while (true) {
            List<Vulnerability> batch = vulnerabilityRepository.findOpenExceptionsAfterId(
                    afterId, PageRequest.of(0, BATCH_SIZE));
            if (batch.isEmpty()) {
                break;
            }
            changed += recalculate(batch, catalog);
            if (batch.size() < BATCH_SIZE) {
                break;
            }
            afterId = batch.get(batch.size() - 1).getId();
        }
        log.info("Exception tracking changed: {} excepted finding(s) got new due dates", changed);
        return changed;
    }

    private int recalculate(List<Vulnerability> batch, WorkflowCatalog catalog) {
        Set<String> assessmentIds = new HashSet<>();
        batch.forEach(v -> assessmentIds.add(v.getAssessmentId()));
        Map<String, String> workflowIdByAssessment = new HashMap<>();
        for (Object[] row : assessmentRepository.findWorkflowIdsByIds(assessmentIds)) {
            workflowIdByAssessment.put((String) row[0], (String) row[1]);
        }

        // A missing assessment or unknown workflow id resolves to Default Workflow, as SlaService.refresh does.
        Map<String, AssessmentWorkflow> workflows = new HashMap<>();
        Map<String, List<Vulnerability>> byWorkflow = new LinkedHashMap<>();
        for (Vulnerability v : batch) {
            AssessmentWorkflow workflow = catalog.forId(workflowIdByAssessment.get(v.getAssessmentId()));
            workflows.put(workflow.getId(), workflow);
            byWorkflow.computeIfAbsent(workflow.getId(), id -> new ArrayList<>()).add(v);
        }

        List<LocalDateTime> dueBefore = batch.stream().map(Vulnerability::getDueAt).toList();
        List<LocalDateTime> warningBefore = batch.stream().map(Vulnerability::getWarningAt).toList();
        byWorkflow.forEach((workflowId, findings) -> slaService.refreshAll(findings, workflows.get(workflowId)));

        List<Vulnerability> changed = new ArrayList<>();
        for (int i = 0; i < batch.size(); i++) {
            Vulnerability v = batch.get(i);
            if (!Objects.equals(dueBefore.get(i), v.getDueAt())
                    || !Objects.equals(warningBefore.get(i), v.getWarningAt())) {
                changed.add(v);
            }
        }
        if (!changed.isEmpty()) {
            vulnerabilityRepository.saveAll(changed);
        }
        return changed.size();
    }
}
