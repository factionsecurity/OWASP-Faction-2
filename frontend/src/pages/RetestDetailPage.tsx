import { useEffect, useState } from 'react';
import VulnId from '../components/VulnId';
import { useNavigate, useParams } from 'react-router-dom';
import { retestApi, vulnerabilitiesApi, reportsApi, applicationsApi, assessmentsApi, inlineImagesApi } from '../api';
import { DEFAULT_WORKFLOW_ID, useWorkflow } from '../hooks/useWorkflow';
import type { Application, Assessment, Retest, RetestClosure, RemediationStage, RetestReportReady, Vulnerability } from '../types';
import ReportPreviewDrawer from '../components/ReportPreviewDrawer';
import RetestReportButton from '../components/RetestReportButton';
import { Copy, Check } from 'lucide-react';
import { usePageTitle } from '../context/PageTitleContext';
import RichTextEditor from '../components/RichTextEditor';
import ConfirmDialog from '../components/ConfirmDialog';
import Page from '../components/Page';
import { SeverityBadge } from '../components';
import { usePermissions } from '../utils/permissions';
import './RetestDetailPage.css';

/**
 * The three ratings a retest can revise. Severity is the closed VulnerabilitySeverity enum;
 * likelihood and impact are free-form strings that happen to use the same scale (matching
 * LIKELIHOOD_IMPACT_OPTIONS in VulnerabilityDetailDrawer), so they can also be cleared.
 */
type RatingKey = 'severity' | 'likelihood' | 'impact';
type RatingValues = Record<RatingKey, string>;

const RATING_FIELDS: { key: RatingKey; label: string; clearable: boolean }[] = [
  { key: 'severity', label: 'Severity', clearable: false },
  { key: 'likelihood', label: 'Likelihood', clearable: true },
  { key: 'impact', label: 'Impact', clearable: true },
];

/**
 * What a passing retest closes. The options come from the configured remediation stages: only the
 * terminal (last) stage closes the finding; earlier stages record that the fix is confirmed there
 * while it stays open.
 *
 * "Close retest only" is deliberately not offered here, though the API still accepts it (and treats
 * an omitted closure the same way) — so with no stages configured the picker is hidden and a pass
 * simply ends the retest.
 */
/**
 * The environment a stage refers to, for the confirmation copy: "Closed In Prod" → "Prod". A stage
 * not named "Closed in …" is used as-is.
 */
function environmentName(stageName: string): string {
  const match = /^\s*closed\s+in\s+(.+)$/i.exec(stageName);
  return match ? match[1].trim() : stageName;
}

function closureOptions(stages: RemediationStage[]): { value: RetestClosure; label: string; hint: string }[] {
  // Stage labels are the configured names verbatim — nothing prepended, since names are often
  // already phrases like "Closed in Dev".
  return stages.map((s, i) => i === stages.length - 1
    ? { value: s.id, label: s.name, hint: 'Closes the vulnerability.' }
    : { value: s.id, label: s.name,
        hint: "Records this stage's remediation date. The finding stays open." });
}

import '../components/VulnerabilityDetailDrawer.css';
import SeverityLevelSelect from '../components/SeverityLevelSelect';

const STATUS_COLORS: Record<string, string> = {
  REQUESTED: '#f59e0b',
  SCHEDULED: '#3b82f6',
  IN_PROGRESS: '#f97316',
  PASSED: '#22c55e',
  FAILED: '#ef4444',
  CANCELLED: '#6b7280',
};

export default function RetestDetailPage() {
  const { id } = useParams<{ id: string }>();
  const navigate = useNavigate();
  const { permissions: userPerms, isExternal } = usePermissions();
  // Internal schedulers only — app owners can request but not schedule
  // canScheduleRetests is staff-only, so the request-only correction it used to carry is gone.
  const permsCanSchedule = userPerms.canScheduleRetests && !isExternal;

  const { setBreadcrumbs } = usePageTitle();
  const [retest, setRetest] = useState<Retest | null>(null);
  const [vuln, setVuln] = useState<Vulnerability | null>(null);
  const [application, setApplication] = useState<Application | null>(null);
  const [loading, setLoading] = useState(true);
  const [downloadError, setDownloadError] = useState('');
  const [previewOpen, setPreviewOpen] = useState(false);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [copiedEmail, setCopiedEmail] = useState<string | null>(null);

  useEffect(() => {
    setBreadcrumbs([
      { label: 'Your Retests', to: '/retests' },
      { label: [vuln?.displayId || retest?.vulnerabilityDisplayId, vuln?.name || retest?.vulnerabilityName].filter(Boolean).join(' ') || 'Retest' },
    ]);
    return () => setBreadcrumbs(null);
  }, [vuln?.name, vuln?.displayId, retest?.vulnerabilityName, retest?.vulnerabilityDisplayId]);

  // Result form state
  const [selectedResult, setSelectedResult] = useState<'PASS' | 'FAIL' | ''>('');
  const [commentDraft, setCommentDraft] = useState('');
  // The retest can re-rate the finding; the vulnerability's severity is the source of truth and is
  // only written on save. `originalSeverity` is what it was when the page loaded, so the note
  // always contrasts against the recorded severity rather than the previous unsaved pick.
  // No default: the last stage closes the finding, so a pass must name a stage on purpose.
  const [closure, setClosure] = useState<RetestClosure>('');
  // A pass that closes at a stage is confirmed first — see the closure ConfirmDialog below.
  const [confirmClosureOpen, setConfirmClosureOpen] = useState(false);
  // The stages come from the workflow of the finding's assessment. Anyone who can't read that
  // assessment gets Default Workflow's stages.
  const [workflowId, setWorkflowId] = useState<string | null>(null);
  useEffect(() => {
    if (!retest?.assessmentId) return;
    assessmentsApi.getById(retest.assessmentId)
      .then(res => setWorkflowId(res.data?.workflowId || DEFAULT_WORKFLOW_ID))
      .catch(() => setWorkflowId(DEFAULT_WORKFLOW_ID));
  }, [retest?.assessmentId]);
  const workflow = useWorkflow(workflowId);
  const remediationStages: RemediationStage[] = workflow?.remediationStages ?? [];
  const [ratingDrafts, setRatingDrafts] = useState<RatingValues>({ severity: '', likelihood: '', impact: '' });
  const [originalRatings, setOriginalRatings] = useState<RatingValues>({ severity: '', likelihood: '', impact: '' });
  const [saving, setSaving] = useState(false);
  const [completing, setCompleting] = useState(false);

  const [showDeleteConfirm, setShowDeleteConfirm] = useState(false);
  const [showAssignConfirm, setShowAssignConfirm] = useState(false);
  const [assigning, setAssigning] = useState(false);
  const [assignError, setAssignError] = useState('');
  // Who had the retest before "Re-assign to me", kept so the take-over can be undone from this
  // page. Null once undone or when there was nobody to hand it back to.
  const [undoAssignees, setUndoAssignees] = useState<string[] | null>(null);
  // Keyed by user id, like assignedAssessorIds — same source the vulnerability drawer's "Assign me" uses.
  const currentUserId = (() => {
    try { return JSON.parse(localStorage.getItem('user') || '{}').id || ''; }
    catch { return ''; }
  })();
  const [deleting, setDeleting] = useState(false);

  // Evidence: bound to the same draft whether the finding is still open or already closed
  // (post-completion editing is gated by evidenceEditable, checked at render time).
  const [evidenceDraft, setEvidenceDraft] = useState('');
  const [savingEvidence, setSavingEvidence] = useState(false);
  const [evidenceSaveError, setEvidenceSaveError] = useState('');

  // Prior retests on the same finding, most recent first — the "Retest History" card.
  const [history, setHistory] = useState<Retest[]>([]);

  // Set once Save & Close completes and the assessment has retests ready to report.
  const [readyBanner, setReadyBanner] = useState<RetestReportReady | null>(null);

  useEffect(() => {
    if (!id) return;
    loadData(id);
  }, [id]);

  const loadData = async (retestId: string) => {
    setLoading(true);
    try {
      const retestRes = await retestApi.getById(retestId);
      if (retestRes.success && retestRes.data) {
        const r = retestRes.data;
        setRetest(r);
        setCommentDraft(r.comment || '');
        setSelectedResult((r.result as 'PASS' | 'FAIL') || '');
        setEvidenceDraft(r.evidence || '');

        // Load prior completed retests on the same finding for the history card.
        try {
          const historyRes = await retestApi.getAll({ vulnerabilityId: r.vulnerabilityId });
          if (historyRes.success && historyRes.data) {
            const prior = historyRes.data
              .filter(h => h.id !== r.id && (h.status === 'PASSED' || h.status === 'FAILED'))
              .sort((a, b) => new Date(b.closedDate || 0).getTime() - new Date(a.closedDate || 0).getTime());
            setHistory(prior);
          }
        } catch {
          // ignore
        }

        // Load the linked vulnerability
        try {
          const vulnRes = await vulnerabilitiesApi.getById(r.assessmentId, r.vulnerabilityId);
          if (vulnRes.success && vulnRes.data) {
            setVuln(vulnRes.data);
            const current: RatingValues = {
              severity: vulnRes.data.severity ? String(vulnRes.data.severity) : '',
              likelihood: vulnRes.data.likelihood ?? '',
              impact: vulnRes.data.impact ?? '',
            };
            setRatingDrafts(current);
            setOriginalRatings(current);
          }
        } catch {
          // ignore
        }

        // Load application for stakeholders
        if (r.applicationId) {
          try {
            const appRes = await applicationsApi.getById(r.applicationId);
            if (appRes.success && appRes.data) setApplication(appRes.data);
          } catch {
            // ignore
          }
        }

      }
    } catch {
      // ignore
    } finally {
      setLoading(false);
    }
  };

  const handleRatingChange = (key: RatingKey, next: string) => {
    setRatingDrafts(prev => ({ ...prev, [key]: next }));
  };

  // Only an in-flight retest re-rates: REQUESTED has no assessor working it yet, and a completed
  // or cancelled retest is history.
  const canRerate = !!retest && !!vuln && userPerms.canEditVulnerabilities
    && retest.status !== 'REQUESTED' && retest.status !== 'PASSED'
    && retest.status !== 'FAILED' && retest.status !== 'CANCELLED';

  /** A rating: a picker while the retest is in flight, the recorded badge once it's history. */
  const renderRating = (key: RatingKey, current: string) => {
    if (!canRerate) {
      return current
        ? <SeverityBadge severity={current} />
        : <span className="vuln-drawer-field-value">—</span>;
    }
    const field = RATING_FIELDS.find(f => f.key === key)!;
    return (
      <SeverityLevelSelect
        className="retest-rating-select"
        value={ratingDrafts[key]}
        onChange={(v) => handleRatingChange(key, v)}
        allowEmpty={field.clearable}
      />
    );
  };

  /**
   * Ratings the assessor changed, as a retest-request payload fragment. Sent with the retest save:
   * the vulnerability API refuses to modify a finalized assessment, and a retest always runs on
   * one, so the backend applies these and records the change comment on the finding.
   */
  /** Re-read the finding after a save so the panel shows what the server actually stored. */
  const reloadVulnerability = async () => {
    if (!retest) return;
    try {
      const res = await vulnerabilitiesApi.getById(retest.assessmentId, retest.vulnerabilityId);
      if (res.success && res.data) setVuln(res.data);
    } catch { /* the ratings saved; a stale panel is refreshed on the next load */ }
  };

  const changedRatings = () => {
    const payload: { severity?: string; likelihood?: string; impact?: string } = {};
    for (const f of RATING_FIELDS) {
      if (ratingDrafts[f.key] !== originalRatings[f.key]) payload[f.key] = ratingDrafts[f.key];
    }
    return payload;
  };

  const handleSave = async () => {
    if (!retest) return;
    setSaving(true);
    try {
      const res = await retestApi.update(retest.id, { comment: commentDraft, evidence: evidenceDraft, ...changedRatings() });
      if (res.success && res.data) {
        setRetest(res.data);
        setOriginalRatings(ratingDrafts);
        await reloadVulnerability();
      }
    } catch {
      // ignore
    } finally {
      setSaving(false);
    }
  };

  const handleSaveAndClose = async () => {
    if (!retest || !selectedResult) return;
    setCompleting(true);
    try {
      const res = await retestApi.complete(retest.id, {
        ...changedRatings(),
        result: selectedResult,
        comment: commentDraft,
        evidence: evidenceDraft,
        // Only meaningful on a pass; the server ignores it on a fail.
        ...(selectedResult === 'PASS' && closure ? { closure } : {}),
      });
      if (res.success && res.data) {
        const completed = res.data;
        const ready = await retestApi.getReadyForReport().catch(() => null);
        const row = ready?.data?.find((x) => x.assessmentId === completed.assessmentId && x.hasRetestTemplate);
        if (row) {
          setRetest(completed);
          setEvidenceDraft(completed.evidence || '');
          setReadyBanner(row);
        } else {
          navigate('/retests');
        }
      }
    } catch {
      // ignore
    } finally {
      setCompleting(false);
    }
  };

  // Assessment-scoped, like AssessmentDetail's handler — the report renders these inline, and an
  // image saved under the wrong assessment would 404 out of the generated document.
  const handleInlineImageUpload = async (file: File): Promise<string> => {
    if (!retest) throw new Error('No assessment ID');
    const res = await inlineImagesApi.upload(retest.assessmentId, file);
    if (!res.success || !res.data) throw new Error('Image upload failed');
    return res.data.url;
  };

  const handleSaveEvidence = async () => {
    if (!retest) return;
    setSavingEvidence(true);
    setEvidenceSaveError('');
    try {
      const res = await retestApi.update(retest.id, { evidence: evidenceDraft });
      if (res.success && res.data) {
        setRetest(res.data);
        setEvidenceDraft(res.data.evidence || '');
      }
    } catch (err: any) {
      setEvidenceSaveError(err.response?.data?.message || 'Failed to save evidence');
    } finally {
      setSavingEvidence(false);
    }
  };

  const handleDownloadReport = () => {
    if (!retest) return;
    setDownloadError('');
    window.open(reportsApi.getDownloadUrl(retest.assessmentId), '_blank');
  };

  const handleCopyEmail = (email: string) => {
    navigator.clipboard.writeText(email).then(() => {
      setCopiedEmail(email);
      setTimeout(() => setCopiedEmail(null), 2000);
    });
  };

  const handleAssignToMe = async () => {
    if (!retest) return;
    setAssigning(true);
    const previous = retest.assignedAssessorIds || [];
    try {
      const res = await retestApi.assignToMe(retest.id);
      if (res.success && res.data) setRetest(res.data);
      // A scheduled retest must keep an assessor, so an unassigned one has nothing to return to.
      setUndoAssignees(previous.length > 0 ? previous : null);
      setShowAssignConfirm(false);
    } catch (err: any) {
      setAssignError(err.response?.data?.message || 'Could not re-assign this retest');
      setShowAssignConfirm(false);
    } finally {
      setAssigning(false);
    }
  };

  const handleUndoAssign = async () => {
    if (!retest || !undoAssignees) return;
    setAssigning(true);
    setAssignError('');
    try {
      const res = await retestApi.update(retest.id, { assignedAssessorIds: undoAssignees });
      if (res.success && res.data) setRetest(res.data);
      setUndoAssignees(null);
    } catch (err: any) {
      setAssignError(err.response?.data?.message || 'Could not undo the re-assignment');
    } finally {
      setAssigning(false);
    }
  };

  const handleDelete = async () => {
    if (!retest) return;
    setDeleting(true);
    try {
      await retestApi.cancel(retest.id);
      navigate('/retests');
    } catch {
      // ignore
    } finally {
      setDeleting(false);
      setShowDeleteConfirm(false);
    }
  };

  if (loading) {
    return (
      <div className="retest-detail-page">
        <div className="retest-detail-header">
          <h2>Loading…</h2>
        </div>
      </div>
    );
  }

  if (!retest) {
    return (
      <div className="retest-detail-page">
        <div className="retest-detail-header">
          <h2>Retest not found</h2>
        </div>
      </div>
    );
  }

  const statusColor = STATUS_COLORS[retest.status] || '#6b7280';

  return (
    <Page fill className="retest-detail-page">
      <div className="retest-detail-header">
        <h2 className="retest-detail-title">
          {(vuln?.displayId || retest.vulnerabilityDisplayId) && (
            <VulnId value={vuln?.displayId || retest.vulnerabilityDisplayId} />
          )}
          <span>{vuln?.name || retest.vulnerabilityName || 'Retest Detail'}</span>
        </h2>
        <span
          style={{
            display: 'inline-block',
            padding: '0.2rem 0.6rem',
            borderRadius: '999px',
            background: statusColor + '22',
            color: statusColor,
            fontSize: '0.75rem',
            fontWeight: 600,
            textTransform: 'uppercase',
          }}
        >
          {retest.status.replace('_', ' ')}
        </span>
      </div>

      {readyBanner && (
        <div className="retest-ready-banner" role="status">
          <span>
            {readyBanner.passedCount + readyBanner.failedCount} retest{readyBanner.passedCount + readyBanner.failedCount === 1 ? '' : 's'} on {readyBanner.assessmentName} {readyBanner.passedCount + readyBanner.failedCount === 1 ? 'is' : 'are'} ready to report.
          </span>
          <RetestReportButton assessmentId={readyBanner.assessmentId} hasRetestTemplate label="Generate retest report" />
          <button type="button" className="retest-btn retest-btn--secondary" onClick={() => setReadyBanner(null)}>Later</button>
        </div>
      )}

      <div className="retest-detail-content">
        {/* Left: vulnerability details */}
        <div className="retest-detail-vuln-panel">
          {vuln ? (
            <>
              {/* Core fields grid — same order as VulnerabilityDetailDrawer */}
              <section className="vuln-drawer-section" style={{ marginBottom: '1.5rem' }}>
                <div className="vuln-drawer-grid">

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Name</span>
                    <span className="vuln-drawer-field-value">{vuln.name}</span>
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Severity</span>
                    {renderRating('severity', vuln.severity ? String(vuln.severity) : '')}
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Asset / Location</span>
                    <span className="vuln-drawer-field-value">{vuln.assetLocation || '—'}</span>
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Likelihood</span>
                    {renderRating('likelihood', vuln.likelihood ?? '')}
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">CVSS Score</span>
                    <span className="vuln-drawer-field-value">
                      {vuln.cvssScore != null ? vuln.cvssScore.toFixed(1) : '—'}
                    </span>
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Impact</span>
                    {renderRating('impact', vuln.impact ?? '')}
                  </div>

                  <div className="vuln-drawer-field vuln-drawer-field--cvss">
                    <span className="vuln-drawer-field-label">CVSS Vector</span>
                    <span className="vuln-drawer-field-value vuln-monospace">{vuln.cvssString || '—'}</span>
                  </div>

                  <div className="vuln-drawer-field">
                    <span className="vuln-drawer-field-label">Tracking ID</span>
                    <span className="vuln-drawer-field-value">{vuln.trackingId || '—'}</span>
                  </div>

                  {vuln.openedAt && (
                    <div className="vuln-drawer-field">
                      <span className="vuln-drawer-field-label">Opened</span>
                      <span className="vuln-drawer-field-value">
                        {new Date(vuln.openedAt).toLocaleDateString()}
                      </span>
                    </div>
                  )}

                </div>
              </section>

              {/* Rich text sections — always shown */}
              {(['description', 'recommendation', 'details'] as const).map(field => {
                const titles = { description: 'Description', recommendation: 'Recommendation', details: 'Technical Details' };
                const value = vuln[field];
                return (
                  <section key={field} className="vuln-drawer-section" style={{ marginBottom: '1.5rem' }}>
                    <h3 className="vuln-drawer-section-title">{titles[field]}</h3>
                    {value
                      ? <RichTextEditor value={value} disabled />
                      : <span className="vuln-drawer-field-value" style={{ color: 'var(--text-muted)' }}>—</span>}
                  </section>
                );
              })}

              {/* User-defined fields */}
              {vuln.fieldDefinitions?.length > 0 && (
                <section className="vuln-drawer-section" style={{ marginBottom: '1.5rem' }}>
                  <h3 className="vuln-drawer-section-title">Additional Fields</h3>
                  <div className="vuln-drawer-grid">
                    {vuln.fieldDefinitions.map(fd => (
                      <div key={fd.id} className="vuln-drawer-field">
                        <span className="vuln-drawer-field-label">{fd.displayName}</span>
                        <span className="vuln-drawer-field-value">
                          {vuln.fieldValues?.[fd.id] || '—'}
                        </span>
                      </div>
                    ))}
                  </div>
                </section>
              )}
            </>
          ) : (
            <p style={{ color: 'var(--text-muted)' }}>Vulnerability details unavailable.</p>
          )}
        </div>

        {/* Right: retest details */}
        <div className="retest-detail-panel">
          <div className="retest-detail-card">
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: '1rem' }}>
              <h3 style={{ margin: 0 }}>Retest Details</h3>
              <div style={{ display: 'flex', flexDirection: 'column', gap: '0.4rem', alignItems: 'stretch' }}>
                <button
                  type="button"
                  className="retest-btn retest-btn--secondary"
                  style={{ fontSize: '0.8rem', padding: '0.3rem 0.75rem' }}
                  onClick={handleDownloadReport}
                >
                  Download Report
                </button>
                <button
                  type="button"
                  className="retest-btn retest-btn--secondary"
                  style={{ fontSize: '0.8rem', padding: '0.3rem 0.75rem' }}
                  onClick={() => setPreviewOpen(true)}
                  disabled={previewLoading}
                >
                  {previewLoading ? 'Loading Preview…' : 'Preview Report'}
                </button>
              </div>
            </div>
            {downloadError && (
              <p style={{ fontSize: '0.8rem', color: '#ef4444', margin: '0 0 0.75rem 0' }}>{downloadError}</p>
            )}

            <div className="retest-detail-field">
              <div className="retest-detail-field-label">Assessment</div>
              <div className="retest-detail-field-value">{retest.assessmentName || retest.assessmentId}</div>
            </div>

            <div className="retest-detail-field">
              <div className="retest-detail-field-label">Scheduled Start</div>
              <div className="retest-detail-field-value">
                {retest.scheduledStartDate ? new Date(retest.scheduledStartDate).toLocaleDateString() : '-'}
              </div>
            </div>

            <div className="retest-detail-field">
              <div className="retest-detail-field-label">Scheduled End</div>
              <div className="retest-detail-field-value">
                {retest.scheduledEndDate ? new Date(retest.scheduledEndDate).toLocaleDateString() : '-'}
              </div>
            </div>

            {retest.closedDate && (
              <div className="retest-detail-field">
                <div className="retest-detail-field-label">Closed</div>
                <div className="retest-detail-field-value">
                  {new Date(retest.closedDate).toLocaleDateString()}
                </div>
              </div>
            )}

            {/* Always rendered: several assessors can share a retest, so "who else is on this"
                is part of reading it — and an empty list is itself worth seeing. */}
            <div className="retest-detail-field">
              <div className="retest-detail-field-label retest-assessors-label">
                Assessors
                {(retest.status === 'SCHEDULED' || retest.status === 'IN_PROGRESS')
                  && currentUserId && !(retest.assignedAssessorIds || []).includes(currentUserId) && (
                  <button
                    type="button"
                    className="retest-assign-me-btn"
                    onClick={() => { setAssignError(''); setShowAssignConfirm(true); }}
                    disabled={assigning}
                  >
                    Re-assign to me
                  </button>
                )}
              </div>
              {assignError && <div className="retest-assign-error">{assignError}</div>}
              {undoAssignees && (
                <div className="retest-assign-undo" role="status">
                  Re-assigned to you.
                  <button type="button" onClick={handleUndoAssign} disabled={assigning}>
                    {assigning ? 'Undoing…' : 'Undo'}
                  </button>
                </div>
              )}
              {retest.assignedAssessorNames && retest.assignedAssessorNames.length > 0 ? (
                <div className="retest-assessors-list">
                  {retest.assignedAssessorNames.map((name, i) => (
                    <span key={i} className="retest-assessor-item">{name}</span>
                  ))}
                </div>
              ) : (
                <div className="retest-detail-field-value">Unassigned</div>
              )}
            </div>

            {retest.scope && (
              <div className="retest-detail-field">
                <div className="retest-detail-field-label">Scope</div>
                <div className="retest-detail-field-value">
                  <RichTextEditor value={retest.scope} disabled />
                </div>
              </div>
            )}

            {application && (application.stakeHolders?.length || application.appOwner?.email) && (
              <div className="retest-detail-field">
                <div className="retest-detail-field-label">Stakeholders</div>
                <div className="retest-assessors-list">
                  {application.appOwner?.email && (
                    <div className="retest-stakeholder-row">
                      <span className="retest-assessor-item">
                        {application.appOwner.fullName || application.appOwner.email} — App Owner
                      </span>
                      <button type="button" className="retest-copy-btn" onClick={() => handleCopyEmail(application.appOwner!.email)} title={`Copy ${application.appOwner.email}`}>
                        {copiedEmail === application.appOwner.email ? <Check size={13} /> : <Copy size={13} />}
                      </button>
                    </div>
                  )}
                  {application.stakeHolders?.map((s, i) => (
                    <div key={i} className="retest-stakeholder-row">
                      <span className="retest-assessor-item">
                        {s.name}{s.role ? ` — ${s.role}` : ''}
                      </span>
                      <button type="button" className="retest-copy-btn" onClick={() => handleCopyEmail(s.email)} title={`Copy ${s.email}`}>
                        {copiedEmail === s.email ? <Check size={13} /> : <Copy size={13} />}
                      </button>
                    </div>
                  ))}
                </div>
              </div>
            )}

          </div>

          {/* Requested retests must be scheduled (dates + assessors) before completion */}
          {retest.status === 'REQUESTED' && (
            <div className="retest-detail-card">
              <h3>Retest Requested</h3>
              <p style={{ margin: '0 0 0.75rem', color: 'var(--text-muted)', fontSize: '0.875rem' }}>
                This retest was requested by the application owner and is awaiting scheduling.
              </p>
              {permsCanSchedule && (
                <button
                  type="button"
                  className="retest-btn retest-btn--primary"
                  onClick={() => navigate('/retests/schedule', {
                    state: {
                      retestId: retest.id,
                      existingRetest: retest,
                      assessmentId: retest.assessmentId,
                      vulnerabilityIds: [retest.vulnerabilityId],
                      vulnerabilities: vuln ? [vuln] : [],
                    },
                  })}
                >
                  Schedule Retest
                </button>
              )}
            </div>
          )}

          {/* Result form */}
          {retest.status !== 'REQUESTED' && retest.status !== 'PASSED' && retest.status !== 'FAILED' && retest.status !== 'CANCELLED' && (
            <div className="retest-detail-card">
              <h3>Complete Retest</h3>
              <div className="retest-result-form">
                <div className="retest-detail-field-label" style={{ marginBottom: '0.5rem' }}>Evidence <span className="retest-detail-field-hint">Included in the retest report</span></div>
                <RichTextEditor
                  value={evidenceDraft}
                  onChange={setEvidenceDraft}
                  onImageUpload={handleInlineImageUpload}
                  placeholder="Requests, responses, screenshots: what shows this is fixed or still open…"
                  expandable
                />

                <div className="retest-detail-field-label" style={{ marginBottom: '0.5rem', marginTop: '1rem' }}>Result</div>
                <div className="retest-result-options">
                  <button
                    type="button"
                    className={`retest-result-option retest-result-option--pass${selectedResult === 'PASS' ? ' selected' : ''}`}
                    onClick={() => setSelectedResult('PASS')}
                  >
                    Pass
                  </button>
                  <button
                    type="button"
                    className={`retest-result-option retest-result-option--fail${selectedResult === 'FAIL' ? ' selected' : ''}`}
                    onClick={() => setSelectedResult('FAIL')}
                  >
                    Fail
                  </button>
                </div>

                {selectedResult === 'PASS' && remediationStages.length > 0 && (
                  <div className="retest-closure">
                    <div className="retest-detail-field-label" style={{ marginBottom: '0.5rem' }}>
                      What does this close?
                    </div>
                    <div className="retest-closure-options">
                      {closureOptions(remediationStages).map(o => (
                        <label
                          key={o.value}
                          className={`retest-closure-option${closure === o.value ? ' selected' : ''}`}
                        >
                          <input
                            type="radio"
                            name="retest-closure"
                            value={o.value}
                            checked={closure === o.value}
                            onChange={() => setClosure(o.value)}
                          />
                          <span className="retest-closure-label">{o.label}</span>
                          <span className="retest-closure-hint">{o.hint}</span>
                        </label>
                      ))}
                    </div>
                  </div>
                )}

                {(() => {
                  // The last stage closes the finding: it reports the fix as mitigated there and the
                  // finding leaves tracking, so it gets the red warning. Earlier stages only record a
                  // date and keep the finding open, so a yellow confirmation is enough.
                  const index = remediationStages.findIndex((st) => st.id === closure);
                  if (index < 0) return null;
                  const env = environmentName(remediationStages[index].name);
                  const closesFinding = index === remediationStages.length - 1;
                  return (
                    <ConfirmDialog
                      isOpen={confirmClosureOpen}
                      onClose={() => setConfirmClosureOpen(false)}
                      onConfirm={async () => {
                        await handleSaveAndClose();
                        setConfirmClosureOpen(false);
                      }}
                      title={`Close in ${env}?`}
                      message={closesFinding
                        ? `This will report the vulnerability as mitigated in ${env} and will stop tracking it. Are you sure you want to close in ${env}?`
                        : `Are you sure you want to close in ${env}?`}
                      confirmText={`Close in ${env}`}
                      variant={closesFinding ? 'danger' : 'warning'}
                      isLoading={completing}
                    />
                  );
                })()}

                <div className="retest-detail-field-label" style={{ marginBottom: '0.5rem' }}>Comment <span className="retest-detail-field-hint">Internal only, not included in the retest report</span></div>
                <RichTextEditor
                  value={commentDraft}
                  onChange={setCommentDraft}
                  onImageUpload={handleInlineImageUpload}
                  placeholder="Add a comment about this retest…"
                  expandable
                />

                <div className="retest-result-actions">
                  <button
                    type="button"
                    className="retest-btn retest-btn--secondary"
                    onClick={handleSave}
                    disabled={saving}
                  >
                    {saving ? 'Saving…' : 'Save'}
                  </button>
                  <button
                    type="button"
                    className="retest-btn retest-btn--primary"
                    onClick={() => (selectedResult === 'PASS' && closure
                      ? setConfirmClosureOpen(true)
                      : handleSaveAndClose())}
                    disabled={completing || !selectedResult
                      || (selectedResult === 'PASS' && remediationStages.length > 0 && !closure)}
                  >
                    {completing ? 'Completing…' : 'Save & Close'}
                  </button>
                </div>
              </div>
            </div>
          )}

          {/* Show result if completed */}
          {(retest.status === 'PASSED' || retest.status === 'FAILED') && (
            <div className="retest-detail-card">
              <h3>Result</h3>
              <div className="retest-detail-field">
                <div className="retest-detail-field-label">Outcome</div>
                <div className="retest-detail-field-value" style={{
                  color: retest.result === 'PASS' ? '#22c55e' : '#ef4444',
                  fontWeight: 600,
                }}>
                  {retest.result}
                </div>
              </div>
              {retest.comment && (
                <div className="retest-detail-field">
                  <div className="retest-detail-field-label">Comment <span className="retest-detail-field-hint">Internal only, not included in the retest report</span></div>
                  <div className="retest-detail-field-value">
                    <RichTextEditor value={retest.comment} disabled />
                  </div>
                </div>
              )}

              <div className="retest-detail-field">
                <div className="retest-detail-field-label">Evidence <span className="retest-detail-field-hint">Included in the retest report</span></div>
                {retest.evidenceEditable ? (
                  <>
                    <RichTextEditor
                      value={evidenceDraft}
                      onChange={setEvidenceDraft}
                      onImageUpload={handleInlineImageUpload}
                      placeholder="Requests, responses, screenshots: what shows this is fixed or still open…"
                      expandable
                    />
                    <div style={{ marginTop: '0.5rem', display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
                      <button
                        type="button"
                        className="retest-btn retest-btn--secondary"
                        style={{ fontSize: '0.8rem', padding: '0.3rem 0.75rem' }}
                        onClick={handleSaveEvidence}
                        disabled={savingEvidence}
                      >
                        {savingEvidence ? 'Saving…' : 'Save Evidence'}
                      </button>
                      {evidenceSaveError && (
                        <span style={{ fontSize: '0.8rem', color: '#ef4444' }}>{evidenceSaveError}</span>
                      )}
                    </div>
                  </>
                ) : retest.evidence ? (
                  <>
                    <RichTextEditor value={retest.evidence} disabled />
                    {retest.evidenceLockedAt && (
                      <div style={{ marginTop: '0.4rem', fontSize: '0.8rem', color: 'var(--text-muted)' }}>
                        Included in the retest report generated{' '}
                        {new Date(retest.assessmentRetestReportGeneratedAt ?? retest.evidenceLockedAt).toLocaleDateString()}
                      </div>
                    )}
                  </>
                ) : (
                  <div className="retest-detail-field-value" style={{ color: 'var(--text-muted)' }}>
                    No evidence recorded.
                  </div>
                )}
              </div>
            </div>
          )}

          {/* Retest History: prior completed retests on the same finding */}
          {history.length > 0 && (
            <div className="retest-detail-card">
              <h3>Retest History</h3>
              {history.map(h => (
                <details key={h.id} className="retest-history-entry">
                  <summary className="retest-history-summary">
                    <span
                      className="retest-history-result"
                      style={{ color: h.result === 'PASS' ? '#22c55e' : '#ef4444' }}
                    >
                      {h.result === 'PASS' ? 'Passed' : 'Failed'}
                    </span>
                    <span className="retest-history-date">
                      {h.closedDate ? new Date(h.closedDate).toLocaleDateString() : '-'}
                    </span>
                    <span className="retest-history-by">{h.completedByName || '-'}</span>
                  </summary>
                  <div className="retest-history-body">
                    {h.evidence
                      ? <RichTextEditor value={h.evidence} disabled />
                      : <div className="retest-detail-field-value" style={{ color: 'var(--text-muted)' }}>No evidence recorded.</div>}
                  </div>
                </details>
              ))}
            </div>
          )}

          {/* Cancel retest — only while it's still open; a completed retest is a record */}
          {retest.status !== 'PASSED' && retest.status !== 'FAILED' && retest.status !== 'CANCELLED' && (
            <button
              type="button"
              className="retest-btn"
              style={{ background: 'rgba(239,68,68,0.1)', color: '#ef4444', border: 'none', marginTop: '0.5rem' }}
              onClick={() => setShowDeleteConfirm(true)}
            >
              Cancel Retest
            </button>
          )}
        </div>
      </div>

      <ConfirmDialog
        isOpen={showAssignConfirm}
        onClose={() => setShowAssignConfirm(false)}
        onConfirm={handleAssignToMe}
        title="Re-assign Retest"
        message={retest.assignedAssessorNames && retest.assignedAssessorNames.length > 0
          ? `This retest will be taken off ${retest.assignedAssessorNames.join(', ')} and assigned to you alone. They'll be notified.`
          : 'This retest will be assigned to you.'}
        confirmText="Re-assign to me"
        variant="warning"
        isLoading={assigning}
      />

      <ConfirmDialog
        isOpen={showDeleteConfirm}
        onClose={() => setShowDeleteConfirm(false)}
        onConfirm={handleDelete}
        title="Cancel Retest"
        message="Are you sure you want to cancel this retest? This cannot be undone."
        confirmText="Cancel Retest"
        variant="danger"
        isLoading={deleting}
      />

      <ReportPreviewDrawer
        assessment={previewOpen && retest ? ({
          id: retest.assessmentId,
          name: retest.assessmentName || 'Assessment Report',
        } as Assessment) : null}
        onClose={() => setPreviewOpen(false)}
        onLoadingChange={setPreviewLoading}
      />
    </Page>
  );
}
