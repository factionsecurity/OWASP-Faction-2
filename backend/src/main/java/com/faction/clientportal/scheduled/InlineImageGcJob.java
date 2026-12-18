package com.faction.clientportal.scheduled;

import com.faction.clientportal.model.InlineImage;
import com.faction.clientportal.repository.AssessmentRepository;
import com.faction.clientportal.service.InlineImageService;
import com.faction.clientportal.service.lifecycle.ApplicationLockCheck;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nightly job that deletes orphaned inline images — images that are no longer
 * referenced in any assessment field value.
 *
 * A 24-hour grace period prevents deletion of images that were just uploaded
 * but whose parent field has not yet been saved. Images filed under an assessment of a
 * read-only application (see {@link ApplicationLockCheck}) are left alone.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class InlineImageGcJob {

    private static final int GRACE_PERIOD_HOURS = 24;

    private final InlineImageService inlineImageService;
    private final AssessmentRepository assessmentRepository;
    private final ObjectProvider<ApplicationLockCheck> applicationLockCheck;

    @Scheduled(cron = "0 0 2 * * ?") // 2:00 AM every day
    public void run() {
        LocalDateTime threshold = LocalDateTime.now().minusHours(GRACE_PERIOD_HOURS);
        List<InlineImage> candidates = inlineImageService.findCandidatesForGc(threshold);

        if (candidates.isEmpty()) {
            log.info("Inline image GC: no candidates found");
            return;
        }

        log.info("Inline image GC: checking {} candidate(s) uploaded before {}", candidates.size(), threshold);

        Set<String> lockedAssessments = lockedAssessments(candidates);
        int deleted = 0;
        for (InlineImage image : candidates) {
            if (image.getAssessmentId() != null && lockedAssessments.contains(image.getAssessmentId())) {
                continue;
            }
            if (!inlineImageService.hasRefs(image.getId())) {
                inlineImageService.deleteImage(image);
                deleted++;
            }
        }

        log.info("Inline image GC complete: deleted {}/{} orphaned image(s)", deleted, candidates.size());
    }

    /** The candidates' assessments whose application is read-only, looked up in one query. */
    private Set<String> lockedAssessments(List<InlineImage> candidates) {
        ApplicationLockCheck check = applicationLockCheck == null ? null : applicationLockCheck.getIfAvailable();
        if (check == null || !check.anyLocked()) return Set.of();
        Set<String> assessmentIds = candidates.stream().map(InlineImage::getAssessmentId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (assessmentIds.isEmpty()) return Set.of();
        Set<String> locked = new HashSet<>();
        List<String> ids = List.copyOf(assessmentIds);
        for (int i = 0; i < ids.size(); i += 1000) {
            for (Object[] row : assessmentRepository.findApplicationIdsByIds(ids.subList(i, Math.min(ids.size(), i + 1000)))) {
                String applicationId = (String) row[1];
                if (applicationId != null && check.isLocked(applicationId)) {
                    locked.add((String) row[0]);
                }
            }
        }
        return locked;
    }
}
