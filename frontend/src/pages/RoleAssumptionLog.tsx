import { useEffect, useState } from 'react';
import { auditLogsApi } from '../api';
import type { RoleAssumptionLog as RoleAssumptionLogRow } from '../types';
import DataTable from '../components/DataTable';
import type { Column } from '../components/DataTable';
import { usePersistedState } from '../hooks/usePersistedState';

const TABLE_KEY = 'roleAssumptionLog';

const ACTION_LABELS: Record<RoleAssumptionLogRow['action'], string> = {
  ASSUME: 'Assumed',
  RESUME: 'Resumed',
};

function formatTime(iso?: string): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return isNaN(d.getTime()) ? iso : d.toLocaleString();
}

/**
 * Every time a super admin views the app as another role, and every time they resume their own.
 * A resume carries no role or organization, so those cells are empty for it.
 */
export default function RoleAssumptionLog() {
  const [rows, setRows] = useState<RoleAssumptionLogRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [page, setPage] = usePersistedState(TABLE_KEY, 'page', 0);
  const [pageSize, setPageSize] = usePersistedState(TABLE_KEY, 'pageSize', 25);
  const [total, setTotal] = useState(0);
  const [totalPages, setTotalPages] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    auditLogsApi.getRoleAssumptionLogs(page, pageSize)
      .then(res => {
        if (cancelled) return;
        setRows(res.data || []);
        setTotal(res.pagination?.totalElements ?? 0);
        setTotalPages(res.pagination?.totalPages ?? 0);
      })
      .catch(() => { if (!cancelled) setRows([]); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [page, pageSize]);

  const columns: Column<RoleAssumptionLogRow>[] = [
    { header: 'When', render: r => <span className="logs-time">{formatTime(r.createdAt)}</span> },
    { header: 'User', render: r => r.username || '—' },
    { header: 'Action', render: r => ACTION_LABELS[r.action] || r.action },
    { header: 'Role', render: r => r.roleName || '—' },
    { header: 'Organization', render: r => r.organizationName || '—' },
    { header: 'Sub-organization', render: r => r.subOrganizationName || '—' },
  ];

  return (
    <>
      <p className="logs-intro">
        Each time a super admin views the app as another role, and each time they return to their own.
      </p>

      <DataTable<RoleAssumptionLogRow>
        columns={columns}
        data={rows}
        loading={loading}
        pagination={{ page, pageSize, total, totalPages }}
        onPageChange={setPage}
        onPageSizeChange={(s) => { setPageSize(s); setPage(0); }}
        onSearchChange={() => { /* server-side text search not enabled for logs */ }}
        searchable={false}
        searchPlaceholder="Search role changes"
        idAccessor="id"
        emptyMessage="No role changes recorded yet."
      />
    </>
  );
}
