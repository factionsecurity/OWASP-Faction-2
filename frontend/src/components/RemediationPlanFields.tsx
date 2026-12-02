import { useEffect, useState, type ReactNode } from 'react';
import { Pencil } from 'lucide-react';
import DOMPurify from 'dompurify';
import { Button } from './Button';
import { Input } from './FormControls';
import RichTextEditor from './RichTextEditor';
import type { UpdateRemediationPlanRequest } from '../types';
import { plannedDay, plannedDateToWire, formatPlannedDay } from '../utils/plannedDate';
import './RemediationPlanFields.css';

interface Props {
  plannedRemediationDate?: string;
  remediationPlan?: string;
  /** Internal users only, and only once the finding is open. */
  canEdit: boolean;
  /** Sends only the fields given; resolves once the save has been applied. */
  onSave: (changes: UpdateRemediationPlanRequest) => Promise<void>;
  /** The remediation owner field, shown beside the date on the first line. */
  ownerField?: ReactNode;
}

/**
 * The stored plan as HTML that is safe to put on the page. The plan can be written through the
 * API, so its markup is cleaned before it is shown or loaded into the editor. A plan saved as
 * plain text (before the plan was rich text) becomes paragraphs.
 */
function planHtml(plan: string): string {
  if (!plan) return plan;
  if (/<[a-z][^>]*>/i.test(plan)) return DOMPurify.sanitize(plan);
  const escape = (t: string) => t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  return plan.split(/\n{2,}/).map(p => `<p>${escape(p).replace(/\n/g, '<br>')}</p>`).join('');
}

/** True when the editor's HTML holds no text, e.g. a lone empty paragraph. */
function isBlankHtml(html: string): boolean {
  const doc = new DOMParser().parseFromString(html, 'text/html');
  return !doc.querySelector('img') && (doc.body.textContent ?? '').replace(/\u00a0/g, ' ').trim() === '';
}

/** The server's message when the failed response carries one, else the fallback. */
function errorText(e: unknown, fallback: string): string {
  const msg = (e as { response?: { data?: { message?: unknown } } })?.response?.data?.message;
  return typeof msg === 'string' && msg ? msg : fallback;
}

/** The planned remediation date and the remediation plan of a finding. */
export default function RemediationPlanFields({
  plannedRemediationDate, remediationPlan, canEdit, onSave, ownerField,
}: Props) {
  const storedDay = plannedDay(plannedRemediationDate);
  const storedPlan = planHtml(remediationPlan ?? '');
  const [dayDraft, setDayDraft] = useState(storedDay);
  const [planDraft, setPlanDraft] = useState(storedPlan);
  const [editingPlan, setEditingPlan] = useState(false);
  const [savingDate, setSavingDate] = useState(false);
  const [savingPlan, setSavingPlan] = useState(false);
  const [dateError, setDateError] = useState('');
  const [planError, setPlanError] = useState('');

  // Follow the saved values (a save, or another finding opened in the drawer).
  useEffect(() => { setDayDraft(storedDay); }, [storedDay]);
  useEffect(() => { setPlanDraft(storedPlan); }, [storedPlan]);

  const saveDate = async (changes: UpdateRemediationPlanRequest) => {
    setSavingDate(true);
    setDateError('');
    try { await onSave(changes); }
    catch (e) { setDayDraft(storedDay); setDateError(errorText(e, 'Could not save the planned remediation date.')); }
    finally { setSavingDate(false); }
  };

  const savePlan = async () => {
    setSavingPlan(true);
    setPlanError('');
    try { await onSave({ remediationPlan: isBlankHtml(planDraft) ? '' : planDraft }); setEditingPlan(false); }
    catch (e) { setPlanError(errorText(e, 'Could not save the remediation plan.')); } // the draft stays for a retry
    finally { setSavingPlan(false); }
  };

  return (
    <>
      <div className="vuln-drawer-field vuln-remediation-date-field">
        <div className="vuln-field-label-row">
          <span className="vuln-drawer-field-label">Planned Remediation</span>
        </div>
        {canEdit ? (
          <div className="vuln-status-edit-row">
            <Input
              type="date"
              value={dayDraft}
              disabled={savingDate}
              onChange={e => { setDayDraft(e.target.value); setDateError(''); }}
            />
            {dayDraft && dayDraft !== storedDay && (
              <Button size="sm" disabled={savingDate}
                onClick={() => saveDate({ plannedRemediationDate: plannedDateToWire(dayDraft) })}>
                {savingDate ? 'Saving…' : 'Save'}
              </Button>
            )}
            {storedDay && (
              <Button variant="secondary" size="sm" disabled={savingDate}
                onClick={() => saveDate({ clearPlannedRemediationDate: true })}>
                Clear
              </Button>
            )}
          </div>
        ) : storedDay ? (
          <span className="vuln-drawer-field-value">{formatPlannedDay(storedDay)}</span>
        ) : (
          <span className="vuln-field-empty">—</span>
        )}
        {dateError && <p className="vuln-remediation-plan-error" role="alert">{dateError}</p>}
      </div>

      {ownerField}

      <div className="vuln-drawer-field vuln-remediation-plan-field">
        <div className="vuln-field-label-row">
          <span className="vuln-drawer-field-label">Remediation Plan</span>
          {canEdit && !editingPlan && (
            <button type="button" className="vuln-field-edit-btn" title="Edit Remediation Plan"
              onClick={() => { setPlanDraft(storedPlan); setPlanError(''); setEditingPlan(true); }}>
              <Pencil size={12} />
            </button>
          )}
        </div>
        {canEdit && editingPlan ? (
          <>
            <div className="vuln-remediation-plan-edit">
            <RichTextEditor
              value={planDraft}
              onChange={html => { setPlanDraft(html); setPlanError(''); }}
              placeholder="How and when this will be fixed"
            />
            </div>
            <div className="vuln-remediation-plan-actions">
              <Button variant="secondary" size="sm" disabled={savingPlan}
                onClick={() => { setEditingPlan(false); setPlanDraft(storedPlan); setPlanError(''); }}>
                Cancel
              </Button>
              <Button size="sm" onClick={savePlan} disabled={savingPlan}>
                {savingPlan ? 'Saving…' : 'Save'}
              </Button>
            </div>
          </>
        ) : storedPlan ? (
          <div className="vuln-remediation-plan-view">
            <RichTextEditor value={storedPlan} disabled />
          </div>
        ) : (
          <span className="vuln-field-empty">—</span>
        )}
        {planError && <p className="vuln-remediation-plan-error" role="alert">{planError}</p>}
      </div>
    </>
  );
}
