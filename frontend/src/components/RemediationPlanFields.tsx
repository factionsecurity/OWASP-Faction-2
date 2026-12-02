import { useEffect, useState } from 'react';
import { Button } from './Button';
import { Input, Textarea } from './FormControls';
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
}

const PLAN_MAX = 10000;

/** The server's message when the failed response carries one, else the fallback. */
function errorText(e: unknown, fallback: string): string {
  const msg = (e as { response?: { data?: { message?: unknown } } })?.response?.data?.message;
  return typeof msg === 'string' && msg ? msg : fallback;
}

/** The planned remediation date and the remediation plan text of a finding. */
export default function RemediationPlanFields({
  plannedRemediationDate, remediationPlan, canEdit, onSave,
}: Props) {
  const storedDay = plannedDay(plannedRemediationDate);
  const storedPlan = remediationPlan ?? '';
  const [dayDraft, setDayDraft] = useState(storedDay);
  const [planDraft, setPlanDraft] = useState(storedPlan);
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
    try { await onSave({ remediationPlan: planDraft.trim() }); setPlanDraft(planDraft.trim()); }
    catch (e) { setPlanError(errorText(e, 'Could not save the remediation plan.')); } // the draft stays for a retry
    finally { setSavingPlan(false); }
  };

  return (
    <>
      <div className="vuln-drawer-field">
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

      <div className="vuln-drawer-field vuln-remediation-plan-field">
        <div className="vuln-field-label-row">
          <span className="vuln-drawer-field-label">Remediation Plan</span>
        </div>
        {canEdit ? (
          <>
            <Textarea
              rows={5}
              maxLength={PLAN_MAX}
              value={planDraft}
              disabled={savingPlan}
              onChange={e => { setPlanDraft(e.target.value); setPlanError(''); }}
            />
            {planDraft !== storedPlan && (
              <div className="vuln-remediation-plan-actions">
                <Button size="sm" onClick={savePlan} disabled={savingPlan}>
                  {savingPlan ? 'Saving…' : 'Save'}
                </Button>
              </div>
            )}
          </>
        ) : storedPlan ? (
          <span className="vuln-drawer-field-value vuln-remediation-plan-text">{storedPlan}</span>
        ) : (
          <span className="vuln-field-empty">—</span>
        )}
        {planError && <p className="vuln-remediation-plan-error" role="alert">{planError}</p>}
      </div>
    </>
  );
}
