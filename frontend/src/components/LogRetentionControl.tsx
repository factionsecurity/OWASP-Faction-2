import { useEffect, useState } from 'react';
import { auditLogsApi } from '../api';
import type { LogRetention } from '../types';
import { usePermissions } from '../utils/permissions';
import { Button } from './Button';
import ConfirmDialog from './ConfirmDialog';

/**
 * How long every log is kept. Editable with `config:write`; everyone else who can read the logs
 * just sees the period. Shortening asks first, because the nightly purge cannot be undone.
 */
export default function LogRetentionControl() {
  const { hasPermission } = usePermissions();
  const canEdit = hasPermission('config:write');

  const [retention, setRetention] = useState<LogRetention | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [draft, setDraft] = useState('');
  const [saving, setSaving] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState('');
  const [saved, setSaved] = useState(false);

  const load = () => {
    setLoadError(false);
    auditLogsApi.getRetention()
      .then(res => {
        if (!res.data) { setLoadError(true); return; }
        setRetention(res.data);
        setDraft(String(res.data.days));
      })
      .catch(() => setLoadError(true));
  };

  useEffect(load, []);

  if (loadError) {
    return (
      <div className="logs-retention logs-error" role="alert">
        Could not load the log retention setting.
        <button type="button" className="logs-range-btn" onClick={load}>Retry</button>
      </div>
    );
  }
  if (!retention) return null;

  const parsed = Number(draft);
  const valid = draft.trim() !== '' && Number.isInteger(parsed)
    && parsed >= retention.minDays && parsed <= retention.maxDays;
  const unchanged = valid && parsed === retention.days;

  const persist = async () => {
    setSaving(true);
    setError('');
    try {
      const res = await auditLogsApi.setRetention(parsed);
      if (res.data) {
        setRetention(res.data);
        setDraft(String(res.data.days));
      }
      setConfirming(false);
      setSaved(true);
      setTimeout(() => setSaved(false), 3000);
    } catch {
      setConfirming(false);
      setError('Could not save the retention period.');
    } finally {
      setSaving(false);
    }
  };

  const onSave = () => {
    setSaved(false);
    if (parsed < retention.days) setConfirming(true);
    else void persist();
  };

  if (!canEdit) {
    return <div className="logs-retention">Logs are kept for {retention.days} days</div>;
  }

  return (
    <div className="logs-retention">
      <label className="logs-range-field">
        Keep logs for
        <input
          type="number"
          className="logs-retention-input"
          value={draft}
          min={retention.minDays}
          max={retention.maxDays}
          step={1}
          onChange={e => { setDraft(e.target.value); setSaved(false); setError(''); }}
          aria-label="Days to keep logs"
        />
        days
      </label>
      <Button size="sm" onClick={onSave} disabled={!valid || unchanged || saving}>Save</Button>
      {!valid && (
        <span className="logs-field-error">
          Enter a whole number from {retention.minDays} to {retention.maxDays}.
        </span>
      )}
      {error && <span className="logs-field-error" role="alert">{error}</span>}
      {saved && <span className="logs-saved">Saved</span>}

      <ConfirmDialog
        isOpen={confirming}
        onClose={() => setConfirming(false)}
        onConfirm={persist}
        title="Shorten log retention"
        message={`Entries older than ${valid ? parsed : ''} days in the AI, MCP, user access and user activity logs will be removed tonight. This cannot be undone.`}
        confirmText="Shorten"
        variant="warning"
        isLoading={saving}
      />
    </div>
  );
}
