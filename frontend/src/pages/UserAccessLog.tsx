import { useEffect, useState } from 'react';
import { Download } from 'lucide-react';
import { auditLogsApi } from '../api';
import type { UserAccessLog as UserAccessLogRow } from '../types';
import DataTable from '../components/DataTable';
import type { Column } from '../components/DataTable';
import { Button } from '../components/Button';
import { formatLogTime, saveBlob } from '../utils/logTime';

const EVENT_FILTERS: { label: string; value: '' | UserAccessLogRow['event'] }[] = [
  { label: 'All', value: '' },
  { label: 'Signed in', value: 'SIGN_IN' },
  { label: 'Sign-in failed', value: 'SIGN_IN_FAILED' },
  { label: 'Signed out', value: 'SIGN_OUT' },
];

const EVENT_LABELS: Record<UserAccessLogRow['event'], string> = {
  SIGN_IN: 'Signed in',
  SIGN_IN_FAILED: 'Sign-in failed',
  SIGN_OUT: 'Signed out',
};

const METHOD_LABELS: Record<NonNullable<UserAccessLogRow['method']>, string> = {
  PASSWORD: 'Password',
  SSO: 'Single sign-on',
};

const FAILURE_LABELS: Record<NonNullable<UserAccessLogRow['failureReason']>, string> = {
  BAD_CREDENTIALS: 'Bad credentials',
  ACCOUNT_DISABLED: 'Account disabled',
  ACCOUNT_LOCKED: 'Account locked',
  SSO_REJECTED: 'Single sign-on rejected',
  OTHER: 'Other reason',
};

/** Sign-ins, failed sign-ins and sign-outs — who got in, from where, and who was turned away. */
export default function UserAccessLog() {
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [userInput, setUserInput] = useState('');
  const [username, setUsername] = useState('');
  const [event, setEvent] = useState<'' | UserAccessLogRow['event']>('');

  const [rows, setRows] = useState<UserAccessLogRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(25);
  const [total, setTotal] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [exporting, setExporting] = useState(false);
  const [exportError, setExportError] = useState(false);

  // The user box applies 300 ms after typing stops; a new term starts again from the first page.
  useEffect(() => {
    if (userInput.trim() === username) return;
    const t = setTimeout(() => { setUsername(userInput.trim()); setPage(0); }, 300);
    return () => clearTimeout(t);
  }, [userInput, username]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(false);
    auditLogsApi.getAccessLogs(page, pageSize, { from, to, username, event })
      .then(res => {
        if (cancelled) return;
        setRows(res.data || []);
        setTotal(res.pagination?.totalElements ?? 0);
        setTotalPages(res.pagination?.totalPages ?? 0);
      })
      .catch(() => { if (!cancelled) { setRows([]); setTotal(0); setTotalPages(0); setError(true); } })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [page, pageSize, from, to, username, event, reloadKey]);

  const filtered = !!(from || to || username || event);

  const exportCsv = async () => {
    setExporting(true);
    setExportError(false);
    try {
      saveBlob(await auditLogsApi.exportAccessLogs({ from, to, username, event }), 'user-access-log.csv');
    } catch {
      setExportError(true);
    } finally {
      setExporting(false);
    }
  };

  const columns: Column<UserAccessLogRow>[] = [
    { header: 'When', render: r => <span className="logs-time">{formatLogTime(r.createdAt)}</span> },
    {
      header: 'User',
      render: r => !r.username ? '—'
        : r.userId ? r.username
        : <span className="logs-muted" title="No account has this name">{r.username}</span>,
    },
    { header: 'Event', render: r => EVENT_LABELS[r.event] ?? r.event },
    { header: 'Method', render: r => r.method ? METHOD_LABELS[r.method] ?? r.method : '—' },
    { header: 'IP address', render: r => r.ipAddress || '—' },
    { header: 'Details', render: r => r.failureReason ? FAILURE_LABELS[r.failureReason] ?? r.failureReason : '—' },
  ];

  return (
    <>
      <p className="logs-intro">
        Every sign-in, failed sign-in and sign-out, newest first. The name on a failed sign-in shows only
        its first and last characters, in case a password was typed there; a name in grey does not belong
        to an account.
      </p>

      <div className="logs-range">
        <label className="logs-range-field">
          From (UTC)
          <input type="date" value={from} max={to || undefined}
            onChange={e => { setFrom(e.target.value); setPage(0); }} />
        </label>
        <label className="logs-range-field">
          To (UTC)
          <input type="date" value={to} min={from || undefined}
            onChange={e => { setTo(e.target.value); setPage(0); }} />
        </label>
        <label className="logs-range-field">
          User
          <input type="text" value={userInput} placeholder="Username"
            onChange={e => setUserInput(e.target.value)} />
        </label>
        <label className="logs-range-field">
          Event
          <select value={event} onChange={e => { setEvent(e.target.value as typeof event); setPage(0); }}>
            {EVENT_FILTERS.map(f => <option key={f.label} value={f.value}>{f.label}</option>)}
          </select>
        </label>
        <div className="logs-range-spacer" />
        <Button variant="secondary" size="sm" icon={Download} onClick={exportCsv} disabled={exporting}>
          {exporting ? 'Exporting…' : 'Export CSV'}
        </Button>
      </div>

      {exportError && <div className="logs-error" role="alert">The export failed. Try again.</div>}

      {error ? (
        <div className="logs-error" role="alert">
          Could not load the user access log.
          <button type="button" className="logs-range-btn" onClick={() => setReloadKey(k => k + 1)}>Retry</button>
        </div>
      ) : (
        <DataTable<UserAccessLogRow>
          columns={columns}
          data={rows}
          loading={loading}
          pagination={{ page, pageSize, total, totalPages }}
          onPageChange={setPage}
          onPageSizeChange={(s) => { setPageSize(s); setPage(0); }}
          onSearchChange={() => { /* filters above replace the search box */ }}
          searchable={false}
          searchPlaceholder="Search user access"
          idAccessor="id"
          emptyMessage={filtered ? 'No access events match these filters.' : 'No access events recorded yet.'}
        />
      )}
    </>
  );
}
