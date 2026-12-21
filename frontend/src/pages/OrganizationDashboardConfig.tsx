import { useState, useEffect } from 'react';
import { organizationDashboardApi } from '../api';
import type { OrganizationDashboardConfig as Config } from '../types';
import { Button } from '../components';
import Toast from '../components/Toast';
import './ApplicationIdConfig.css';
import './AiConfigPage.css';
import './OrganizationDashboardConfig.css';

interface SwitchProps {
  id: string;
  label: string;
  help: string;
  checked: boolean;
  disabled: boolean;
  onChange: (checked: boolean) => void;
}

function Switch({ id, label, help, checked, disabled, onChange }: SwitchProps) {
  return (
    <div>
      <label className="ai-toggle od-switch" htmlFor={id}>
        <input
          id={id}
          type="checkbox"
          role="switch"
          aria-describedby={`${id}-help`}
          checked={checked}
          disabled={disabled}
          onChange={(e) => onChange(e.target.checked)}
        />
        <span className="ai-toggle-track" />
        <span className="ai-toggle-label od-switch-label">{label}</span>
      </label>
      <p id={`${id}-help`} className="od-switch-help">{help}</p>
    </div>
  );
}

/** Only ever rendered as a tab of Assessment Config, so it carries no Page wrapper. */
export default function OrganizationDashboardConfig() {
  const [saved, setSaved] = useState<Config | null>(null);
  const [draft, setDraft] = useState<Config | null>(null);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [toast, setToast] = useState<{ type: 'success' | 'error'; message: string } | null>(null);

  useEffect(() => {
    organizationDashboardApi
      .getConfig()
      .then((r) => {
        setSaved(r.data as Config);
        setDraft(r.data as Config);
      })
      .catch((err: any) => {
        const message = err.response?.data?.message || 'Failed to load configuration';
        setLoadError(message);
        setToast({ type: 'error', message });
      })
      .finally(() => setLoading(false));
  }, []);

  const handleSave = async () => {
    if (!draft) return;
    setSaving(true);
    try {
      const r = await organizationDashboardApi.updateConfig(draft);
      setSaved(r.data as Config);
      setDraft(r.data as Config);
      setToast({ type: 'success', message: 'Configuration saved successfully' });
    } catch (err: any) {
      setToast({ type: 'error', message: err.response?.data?.message || 'Failed to save configuration' });
    } finally {
      setSaving(false);
    }
  };

  if (loading) return <div className="aic-loading">Loading...</div>;

  const changed = !!saved && !!draft && (
    saved.showExceptions !== draft.showExceptions
    || saved.showPlannedRemediation !== draft.showPlannedRemediation
    || saved.exceptionsOverrideSla !== draft.exceptionsOverrideSla);
  const set = (patch: Partial<Config>) => setDraft((d) => (d ? { ...d, ...patch } : d));

  return (
    <>
      {toast && <Toast message={toast.message} onDone={() => setToast(null)} variant={toast.type === 'success' ? 'success' : 'danger'} />}
      {loadError && <div className="error-message" role="alert">{loadError}</div>}
      {draft && (
        <div className="aic-form od-form">
          <Switch
            id="od-show-exceptions"
            label="Show exceptions"
            help="Shows the Exceptions section and the Exceptions tile."
            checked={draft.showExceptions}
            disabled={saving}
            onChange={(v) => set({ showExceptions: v })}
          />
          <Switch
            id="od-show-planned"
            label="Show planned remediation"
            help="Shows how open findings are doing against their planned remediation date."
            checked={draft.showPlannedRemediation}
            disabled={saving}
            onChange={(v) => set({ showPlannedRemediation: v })}
          />
          <h3 className="od-section-heading">SLA tracking</h3>
          <Switch
            id="od-exceptions-override-sla"
            label="Exceptions override SLA tracking"
            help="An exception takes a finding out of the open and SLA counts and extends its due date to the exception's expiry. When off, an exception does not change how a finding is tracked."
            checked={draft.exceptionsOverrideSla}
            disabled={saving}
            onChange={(v) => set({ exceptionsOverrideSla: v })}
          />
          <div className="aic-actions">
            <Button onClick={handleSave} disabled={saving || !changed}>
              {saving ? 'Saving...' : 'Save'}
            </Button>
          </div>
        </div>
      )}
    </>
  );
}
