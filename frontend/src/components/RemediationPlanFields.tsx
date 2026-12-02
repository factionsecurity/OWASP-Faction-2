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

  // Follow the saved values (a save, or another finding opened in the drawer).
  useEffect(() => { setDayDraft(storedDay); }, [storedDay]);
  useEffect(() => { setPlanDraft(storedPlan); }, [storedPlan]);

  const saveDate = async (changes: UpdateRemediationPlanRequest) => {
    setSavingDate(true);
    try { await onSave(changes); } catch { setDayDraft(storedDay); } finally { setSavingDate(false); }
  };

  const savePlan = async () => {
    setSavingPlan(true);
    try { await onSave({ remediationPlan: planDraft.trim() }); setPlanDraft(planDraft.trim()); } catch { /* keep the draft to retry */ }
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
              onChange={e => setDayDraft(e.target.value)}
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
      </div>

      <div className="vuln-drawer-field vuln-remediation-plan-field">
        <div className="vuln-field-label-row">
          <span className="vuln-drawer-field-label">Remediation Plan</span>
        </div>
        {canEdit ? (
          <>
            <Textarea
              rows={3}
              maxLength={PLAN_MAX}
              value={planDraft}
              disabled={savingPlan}
              onChange={e => setPlanDraft(e.target.value)}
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
      </div>
    </>
  );
}
