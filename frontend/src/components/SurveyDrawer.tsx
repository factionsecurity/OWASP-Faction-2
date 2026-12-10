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
  const debounceTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);

  const isOpen = !!applicationId && !!surveyId;
  const readOnly = !survey?.canEdit;

  useEffect(() => {
    clearTimeout(debounceTimer.current);
    setSurvey(null);
    setLocalAnswers({});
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
      .catch(() => {})
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; clearTimeout(debounceTimer.current); };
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
    const responses: SurveyResponse[] = (survey.responses ?? []).map(r => ({
      ...r,
      answer: answers[r.questionId] ?? r.answer ?? '',
    }));
    const res = await applicationSurveysApi.update(
      applicationId, survey.id, complete ? { responses, complete: true } : { responses });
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
    clearTimeout(debounceTimer.current);
    debounceTimer.current = setTimeout(() => { persist(updated).catch(() => {}); }, 600);
  };

  const handleSave = async () => {
    clearTimeout(debounceTimer.current);
    setSaving(true);
    try { await persist(localAnswers); } catch { /* silently fail */ } finally { setSaving(false); }
  };

  const handleComplete = async () => {
    if (!allAnswered) return;
    clearTimeout(debounceTimer.current);
    setSubmitting(true);
    try { await persist(localAnswers, true); } catch { /* silently fail */ } finally { setSubmitting(false); }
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
            <p className="survey-drawer-empty">Survey not found.</p>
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
