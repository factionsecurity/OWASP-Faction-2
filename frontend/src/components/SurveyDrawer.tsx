import { useEffect, useState, useRef } from 'react';
import { X } from 'lucide-react';
import { applicationSurveysApi } from '../api';
import type { ApplicationSurvey, SurveyResponse } from '../types';
import './SurveyDrawer.css';

interface Props {
  applicationId: string | null;
  surveyId: string | null;
  /** When given, the header shows this assessment's request state. */
  assessmentId?: string;
  onClose: () => void;
  onSaved?: (s: ApplicationSurvey) => void;
}

function isAnswered(r: SurveyResponse): boolean {
  if (r.fieldType === 'YES_NO') return r.answer === 'Yes' || r.answer === 'No';
  if (r.fieldType === 'DROPDOWN') return !!r.answer;
  return (r.answer ?? '').trim().length > 0;
}

function calcPct(responses: SurveyResponse[]): number {
  if (!responses.length) return 0;
  return Math.round((responses.filter(isAnswered).length / responses.length) * 100);
}

export default function SurveyDrawer({ applicationId, surveyId, assessmentId, onClose, onSaved }: Props) {
  const [survey, setSurvey] = useState<ApplicationSurvey | null>(null);
  const [loading, setLoading] = useState(false);
  const [localAnswers, setLocalAnswers] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState('');
  const debounceTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  // An edit not yet sent; flushed when the drawer closes or switches survey.
  const pending = useRef<{ applicationId: string; surveyId: string; responses: SurveyResponse[] } | null>(null);
  const onSavedRef = useRef(onSaved);
  onSavedRef.current = onSaved;

  const isOpen = !!applicationId && !!surveyId;
  const isComplete = survey?.status === 'COMPLETE';
  const canEdit = !!survey?.canEdit;
  const readOnly = !canEdit || isComplete;

  useEffect(() => {
    setSurvey(null);
    setLocalAnswers({});
    setError('');
    if (!applicationId || !surveyId) return;
    let cancelled = false;
    setLoading(true);
    applicationSurveysApi.get(applicationId, surveyId)
      .then(res => {
        if (cancelled || !res.data) return;
        setSurvey(res.data);
        const map: Record<string, string> = {};
        (res.data.responses ?? []).forEach(r => { map[r.questionId] = r.answer ?? ''; });
        setLocalAnswers(map);
      })
      .catch(() => { if (!cancelled) setError("Couldn't load the survey."); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => {
      cancelled = true;
      clearTimeout(debounceTimer.current);
      // Send an edit made just before closing instead of dropping it.
      const p = pending.current;
      pending.current = null;
      if (p) {
        applicationSurveysApi.update(p.applicationId, p.surveyId, { responses: p.responses })
          .then(res => { if (res.data) onSavedRef.current?.(res.data); })
          .catch(() => {});
      }
    };
  }, [applicationId, surveyId]);

  // Stored responses merged with local edits.
  const liveResponses: SurveyResponse[] = (survey?.responses ?? []).map(r => ({
    ...r,
    answer: localAnswers[r.questionId] ?? r.answer ?? '',
  }));
  const livePct = calcPct(liveResponses);
  const allAnswered = liveResponses.length > 0 && liveResponses.every(isAnswered);

  const persist = async (answers: Record<string, string>, complete?: boolean) => {
    if (!applicationId || !survey) return null;
    pending.current = null;
    const responses: SurveyResponse[] = (survey.responses ?? []).map(r => ({
      ...r,
      answer: answers[r.questionId] ?? r.answer ?? '',
    }));
    const res = await applicationSurveysApi.update(
      applicationId, survey.id,
      complete === undefined ? { responses } : complete ? { responses, complete: true } : { complete: false });
    if (res.data) {
      setSurvey(res.data);
      onSaved?.(res.data);
    }
    return res.data ?? null;
  };

  const handleAnswerChange = (questionId: string, answer: string) => {
    if (readOnly) return;
    const updated = { ...localAnswers, [questionId]: answer };
    setLocalAnswers(updated);
    if (applicationId && survey) {
      pending.current = {
        applicationId,
        surveyId: survey.id,
        responses: (survey.responses ?? []).map(r => ({ ...r, answer: updated[r.questionId] ?? r.answer ?? '' })),
      };
    }
    clearTimeout(debounceTimer.current);
    debounceTimer.current = setTimeout(() => {
      setError('');
      persist(updated).catch(() => setError("Couldn't save your changes. Try Save again."));
    }, 600);
  };

  const handleSave = async () => {
    clearTimeout(debounceTimer.current);
    setSaving(true);
    setError('');
    try { await persist(localAnswers); } catch { setError("Couldn't save the survey."); } finally { setSaving(false); }
  };

  const handleComplete = async () => {
    if (!allAnswered) return;
    clearTimeout(debounceTimer.current);
    setSubmitting(true);
    setError('');
    try { await persist(localAnswers, true); } catch { setError("Couldn't complete the survey."); } finally { setSubmitting(false); }
  };

  const handleReopen = async () => {
    clearTimeout(debounceTimer.current);
    setSubmitting(true);
    setError('');
    try { await persist(localAnswers, false); } catch { setError("Couldn't mark the survey incomplete."); } finally { setSubmitting(false); }
  };

  const request = assessmentId ? survey?.requests?.find(r => r.assessmentId === assessmentId) : undefined;

  return (
    <>
      {isOpen && <div className="drawer-overlay" onClick={onClose} />}
      <div className={`survey-drawer${isOpen ? ' open' : ''}`}>
        <div className="survey-drawer-header">
          <div className="survey-drawer-title">
            <span>{survey?.templateName ?? ''}</span>
            {request && (
              <span className="survey-drawer-subtitle">
                Requested for {request.assessmentName} ·{' '}
                {request.confirmedAt
                  ? `Confirmed by ${request.confirmedBy ?? 'unknown'} on ${new Date(request.confirmedAt).toLocaleDateString()}`
                  : 'Waiting on owner'}
              </span>
            )}
          </div>
          <button className="survey-drawer-close" onClick={onClose} title="Close">
            <X size={18} />
          </button>
        </div>

        <div className="survey-drawer-body">
          {loading ? (
            <p className="survey-drawer-empty">Loading survey…</p>
          ) : !survey ? (
            <p className="survey-drawer-empty">{error || 'Survey not found.'}</p>
          ) : (
            <div className="survey-questions-view">
              <div className="survey-progress-bar-wrap">
                <div className="survey-progress-bar">
                  <div className="survey-progress-fill" style={{ width: `${livePct}%` }} />
                </div>
                <span className="survey-progress-label">{livePct}% complete</span>
              </div>

              <div className="survey-question-list">
                {liveResponses.slice().sort((a, b) => a.order - b.order).map(r => (
                  <div key={r.questionId} className="survey-q-item">
                    <label className="survey-q-label">
                      {r.questionText}
                      {!isAnswered(r) && <span className="survey-q-required">*</span>}
                      {r.changed && <span className="survey-changed-pill">Changed</span>}
                    </label>
                    {r.fieldType === 'TEXTAREA' && (
                      <textarea
                        className="form-input survey-q-textarea"
                        rows={3}
                        value={r.answer ?? ''}
                        onChange={e => handleAnswerChange(r.questionId, e.target.value)}
                        placeholder={readOnly ? '—' : 'Enter your answer…'}
                        readOnly={readOnly}
                      />
                    )}

                    {r.fieldType === 'YES_NO' && (
                      <div className="survey-yn-group">
                        {['Yes', 'No'].map(opt => (
                          <button
                            key={opt}
                            type="button"
                            className={`survey-yn-btn${r.answer === opt ? ' selected' : ''}`}
                            onClick={() => handleAnswerChange(r.questionId, opt)}
                            disabled={readOnly}
                          >
                            {opt}
                          </button>
                        ))}
                      </div>
                    )}

                    {r.fieldType === 'DROPDOWN' && (
                      <select
                        className="form-input"
                        value={r.answer ?? ''}
                        onChange={e => handleAnswerChange(r.questionId, e.target.value)}
                        disabled={readOnly}
                      >
                        <option value="">Select an option…</option>
                        {(r.dropdownOptions ?? []).map(opt => (
                          <option key={opt} value={opt}>{opt}</option>
                        ))}
                      </select>
                    )}
                    {r.changed && (
                      <p className="survey-q-previous">
                        Previously: {r.previousAnswer?.trim() ? r.previousAnswer : 'blank'}
                      </p>
                    )}
                  </div>
                ))}
              </div>

              {error && <div className="drawer-error">{error}</div>}

              {canEdit && isComplete && (
                <div className="survey-submit-row">
                  <button
                    className={`btn btn-secondary btn-md${submitting ? ' btn-disabled' : ''}`}
                    onClick={handleReopen}
                    disabled={submitting}
                  >
                    {submitting ? 'Reopening…' : 'Mark incomplete'}
                  </button>
                </div>
              )}

              {!readOnly && (
                <div className="survey-submit-row">
                  {!allAnswered && (
                    <p className="survey-submit-hint">Answer all questions to complete.</p>
                  )}
                  <div className="survey-submit-actions">
                  <button
                    className={`btn btn-secondary btn-md${saving ? ' btn-disabled' : ''}`}
                    onClick={handleSave}
                    disabled={saving || submitting}
                  >
                    {saving ? 'Saving…' : 'Save'}
                  </button>
                  <button
                    className={`btn btn-primary btn-md${!allAnswered || submitting ? ' btn-disabled' : ''}`}
                    onClick={handleComplete}
                    disabled={!allAnswered || submitting || saving}
                  >
                    {submitting ? 'Completing…' : 'Complete'}
                  </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </>
  );
}
