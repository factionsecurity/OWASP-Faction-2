import { useEffect, useState } from 'react';
import { ChevronDown, ChevronRight, Download } from 'lucide-react';
import { auditLogsApi } from '../api';
import type { UserActivityChange, UserActivityLog as UserActivityLogRow } from '../types';
import DataTable from '../components/DataTable';
import type { Column } from '../components/DataTable';
import { Button } from '../components/Button';
import { formatLogTime, saveBlob } from '../utils/logTime';

/** `API key "ci"`, `MCP`, or nothing for a change made in the web app. */
function viaText(r: UserActivityLogRow): string | null {
  if (r.via === 'API_KEY') return r.viaName ? `via API key "${r.viaName}"` : 'via API key';
  if (r.via === 'MCP') return 'via MCP';
  return null;
}

/** The stored summary opens with the actor's name, which the User column already shows. */
function summaryText(r: UserActivityLogRow): string {
  const prefix = r.username ? `${r.username} ` : '';
  return prefix && r.summary.startsWith(prefix) ? r.summary.slice(prefix.length) : r.summary;
}

const orEmpty = (v: string) => (v === '' ? '(empty)' : v);

/** `Field: before → after`, `Field changed`, or `Field: + a, − b` for a collection. */
function ChangeLine({ change }: { change: UserActivityChange }) {
  const { field, before, after } = change;
  if (before === null && after === null) return <><strong>{field}</strong> changed</>;
  if (before === null) return <><strong>{field}:</strong> {orEmpty(after ?? '')}</>;
  return <><strong>{field}:</strong> {orEmpty(before)} → {orEmpty(after ?? '')}</>;
}

/** Every change made in the platform, one row each, with before-and-after values where recorded. */
export default function UserActivityLog() {
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [userInput, setUserInput] = useState('');
  const [username, setUsername] = useState('');
  const [recordType, setRecordType] = useState('');
  const [searchInput, setSearchInput] = useState('');
  const [q, setQ] = useState('');
  const [recordTypes, setRecordTypes] = useState<string[]>([]);

  const [rows, setRows] = useState<UserActivityLogRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(25);
  const [total, setTotal] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [expanded, setExpanded] = useState<Set<string>>(new Set());
  const [exporting, setExporting] = useState(false);
  const [exportError, setExportError] = useState(false);

  useEffect(() => {
    let cancelled = false;
    auditLogsApi.getActivityRecordTypes()
      .then(res => { if (!cancelled) setRecordTypes(res.data || []); })
      .catch(() => { /* the filter just offers "All record types" */ });
    return () => { cancelled = true; };
  }, []);

  // Text boxes apply 300 ms after typing stops; a new term starts again from the first page.
  useEffect(() => {
    if (userInput.trim() === username) return;
    const t = setTimeout(() => { setUsername(userInput.trim()); setPage(0); }, 300);
    return () => clearTimeout(t);
  }, [userInput, username]);

  useEffect(() => {
    if (searchInput.trim() === q) return;
    const t = setTimeout(() => { setQ(searchInput.trim()); setPage(0); }, 300);
    return () => clearTimeout(t);
  }, [searchInput, q]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(false);
    auditLogsApi.getActivityLogs(page, pageSize, { from, to, username, recordType, q })
      .then(res => {
        if (cancelled) return;
        setRows(res.data || []);
        setTotal(res.pagination?.totalElements ?? 0);
        setTotalPages(res.pagination?.totalPages ?? 0);
        setExpanded(new Set());
      })
      .catch(() => { if (!cancelled) { setRows([]); setTotal(0); setTotalPages(0); setError(true); } })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [page, pageSize, from, to, username, recordType, q, reloadKey]);

  const filtered = !!(from || to || username || recordType || q);

  const toggle = (id: string) => setExpanded(prev => {
    const next = new Set(prev);
    if (next.has(id)) next.delete(id); else next.add(id);
    return next;
  });

  const exportCsv = async () => {
    setExporting(true);
    setExportError(false);
    try {
      saveBlob(await auditLogsApi.exportActivityLogs({ from, to, username, recordType, q }), 'user-activity-log.csv');
    } catch {
      setExportError(true);
    } finally {
      setExporting(false);
    }
  };

  const columns: Column<UserActivityLogRow>[] = [
    { header: 'When', render: r => <span className="logs-time">{formatLogTime(r.createdAt)}</span> },
    {
      header: 'User',
      render: r => {
        const via = viaText(r);
        const viewing = r.viewingAs ? `viewing as ${r.viewingAs}` : null;
        return (
          <div>
            <div>{r.username || '—'}</div>
            {via && <div className="logs-muted logs-subline">{via}</div>}
            {viewing && <div className="logs-muted logs-subline">{viewing}</div>}
          </div>
        );
      },
    },
    {
      header: 'Summary',
      render: r => {
        const hasChanges = r.changes.length > 0;
        const open = expanded.has(r.id);
        return (
          <div className="logs-summary-cell">
            <div className="logs-summary-line">
              {hasChanges && (
                <button
                  type="button"
                  className="logs-expand"
                  aria-expanded={open}
                  aria-label={open ? 'Hide changes' : 'Show changes'}
                  onClick={() => toggle(r.id)}
                >
                  {open ? <ChevronDown size={16} /> : <ChevronRight size={16} />}
                </button>
              )}
              <span>{summaryText(r)}</span>
            </div>
            {hasChanges && open && (
              <ul className="logs-changes">
                {r.changes.map((c, i) => <li key={i}><ChangeLine change={c} /></li>)}
              </ul>
            )}
          </div>
        );
      },
    },
  ];

  return (
    <>
      <p className="logs-intro">
        Every change made in the platform, newest first, with the person who made it. Rows with a
        chevron have before-and-after values.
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
          Record type
          <select value={recordType} onChange={e => { setRecordType(e.target.value); setPage(0); }}>
            <option value="">All record types</option>
            {recordTypes.map(t => <option key={t} value={t}>{t}</option>)}
          </select>
        </label>
        <label className="logs-range-field">
          Search
          <input type="text" value={searchInput} placeholder="Search summaries"
            onChange={e => setSearchInput(e.target.value)} />
        </label>
        <div className="logs-range-spacer" />
        <Button variant="secondary" size="sm" icon={Download} onClick={exportCsv} disabled={exporting}>
          {exporting ? 'Exporting…' : 'Export CSV'}
        </Button>
      </div>

      {exportError && <div className="logs-error" role="alert">The export failed. Try again.</div>}

      {error ? (
        <div className="logs-error" role="alert">
          Could not load the user activity log.
          <button type="button" className="logs-range-btn" onClick={() => setReloadKey(k => k + 1)}>Retry</button>
        </div>
      ) : (
        <DataTable<UserActivityLogRow>
          columns={columns}
          data={rows}
          loading={loading}
          pagination={{ page, pageSize, total, totalPages }}
          onPageChange={setPage}
          onPageSizeChange={(s) => { setPageSize(s); setPage(0); }}
          onSearchChange={() => { /* the Search filter above replaces the table's own box */ }}
          searchable={false}
          searchPlaceholder="Search user activity"
          idAccessor="id"
          emptyMessage={filtered ? 'No activity matches these filters.' : 'No activity recorded yet.'}
        />
      )}
    </>
  );
}
