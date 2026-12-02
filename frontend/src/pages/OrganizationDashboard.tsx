import { useEffect, useMemo, useRef, useState } from 'react';
import type { ElementType, ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  AlarmClock, Bug, CheckCircle2, ChevronRight, CircleDot, Clock, Hourglass, Info,
  ListChecks, Percent, ShieldAlert, ShieldCheck, ShieldX,
} from 'lucide-react';
import Page from '../components/Page';
import SearchableSelect, { MultiSelect, type SelectOption } from '../components/SearchableSelect';
import { organizationDashboardApi, organizationsApi, subOrganizationsApi } from '../api';
import type {
  OrganizationDashboard as Summary, SubOrganization, VulnDrilldownFilters, VulnerabilitySeverity,
} from '../types';
import { useTerminology } from '../context/TerminologyContext';
import { organizationIdsFromParams, vulnerabilitiesLink } from '../utils/vulnDrilldown';
import { SEVERITY_COLORS } from '../utils/vulnSeverity';
import { formatCompact } from '../utils/formatNumber';
import './Dashboard.css';
import './OrganizationDashboard.css';

type Tone = 'primary' | 'success' | 'warning' | 'danger';

/** Whole-number share, `0` when there is nothing to divide by. */
function percent(part: number, whole: number): number {
  return whole > 0 ? Math.round((part / whole) * 100) : 0;
}

/**
 * One number on the dashboard. A count tile is a link to exactly the findings it counts; a percent
 * tile (no `to`) is plain. Built on the shared `stat-card` look so it matches the other dashboards.
 */
function Tile({ label, value, fullValue, icon: Icon, tone, iconColor, to }: {
  label: string;
  value: string;
  /** Unabbreviated value, for the tooltip and the screen-reader name. */
  fullValue?: string;
  icon: ElementType;
  tone?: Tone;
  /** Severity colour for the icon, in place of a tone. */
  iconColor?: string;
  to?: string;
}) {
  const body = (
    <>
      <div
        className={`stat-icon ${iconColor ? 'orgdash-sev-icon' : tone ?? 'primary'}`}
        style={iconColor ? ({ '--orgdash-sev': iconColor } as React.CSSProperties) : undefined}
        aria-hidden="true"
      >
        <Icon size={22} />
      </div>
      <div className="stat-info">
        <p className="stat-label">{label}</p>
        <p className="stat-value" title={fullValue}>{value}</p>
      </div>
    </>
  );

  if (!to) return <div className="stat-card orgdash-tile orgdash-tile--static">{body}</div>;
  return (
    <Link
      to={to}
      className="stat-card orgdash-tile orgdash-tile--link"
      aria-label={`${label}: ${fullValue ?? value}. View these findings`}
    >
      {body}
      <ChevronRight size={18} className="orgdash-tile-go" aria-hidden="true" />
    </Link>
  );
}

function Section({ title, subtitle, children }: { title: string; subtitle?: string; children: ReactNode }) {
  return (
    <section className="orgdash-section">
      <h2 className="orgdash-section-title">
        {title}
        {subtitle && <span className="orgdash-section-sub">{subtitle}</span>}
      </h2>
      {children}
    </section>
  );
}

/**
 * Tracked-finding counts across everything the caller can see, narrowable by organization and
 * sub-organization. Every count opens the Vulnerabilities list filtered to exactly those findings,
 * carrying the page's own filters. Filters live in the address so a view can be bookmarked.
 */
export default function OrganizationDashboard() {
  const { organizationPlural, subOrganizationPlural, severityLabel } = useTerminology();
  const [searchParams, setSearchParams] = useSearchParams();
  const organizationIdsKey = searchParams.get('organizationIds') ?? '';
  const organizationIds = useMemo(
    () => organizationIdsFromParams(new URLSearchParams({ organizationIds: organizationIdsKey })),
    [organizationIdsKey],
  );
  const subOrganizationId = searchParams.get('subOrganizationId') || '';

  const [orgOptions, setOrgOptions] = useState<SelectOption[]>([]);
  const [subOrganizations, setSubOrganizations] = useState<SubOrganization[]>([]);
  const [summary, setSummary] = useState<Summary | undefined>(undefined);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const summaryReq = useRef(0);

  // Both lists are scoped server-side to what the caller can see. A caller without organization
  // read access gets an error here, which simply leaves the filter hidden.
  useEffect(() => {
    organizationsApi.getAll(0, 1000)
      .then(r => setOrgOptions((r.data ?? []).map(o => ({ value: o.id, label: o.name }))))
      .catch(() => setOrgOptions([]));
    subOrganizationsApi.listAll()
      .then(r => setSubOrganizations(r.data ?? []))
      .catch(() => setSubOrganizations([]));
  }, []);

  // Divisions of the selected organizations, or every visible one when none is selected — then
  // names can repeat across organizations, so each carries its owner.
  const subOrgOptions = useMemo<SelectOption[]>(() => {
    const scoped = organizationIds.length > 0
      ? subOrganizations.filter(s => organizationIds.includes(s.organizationId))
      : subOrganizations;
    return scoped.map(s => ({
      value: s.id,
      label: organizationIds.length === 1 || !s.organizationName ? s.name : `${s.name} — ${s.organizationName}`,
    }));
  }, [subOrganizations, organizationIds]);

  useEffect(() => {
    const reqId = ++summaryReq.current;
    setLoading(true);
    setError('');
    organizationDashboardApi.getSummary({
      organizationIds: organizationIds.length ? organizationIds : undefined,
      subOrganizationId: subOrganizationId || undefined,
    })
      .then(r => { if (reqId === summaryReq.current) setSummary(r.data); })
      .catch((err) => {
        if (reqId !== summaryReq.current) return;
        setSummary(undefined);
        setError(err?.response?.data?.message || 'Failed to load the dashboard.');
      })
      .finally(() => { if (reqId === summaryReq.current) setLoading(false); });
  }, [organizationIds, subOrganizationId]);

  /** Write the filters back to the address; an empty filter leaves the address. */
  const updateFilters = (nextOrgIds: string[], nextSubOrgId: string) => {
    const next = new URLSearchParams(searchParams);
    if (nextOrgIds.length) next.set('organizationIds', nextOrgIds.join(','));
    else next.delete('organizationIds');
    if (nextSubOrgId) next.set('subOrganizationId', nextSubOrgId);
    else next.delete('subOrganizationId');
    setSearchParams(next, { replace: true });
  };

  const onOrganizationsChange = (values: string[]) => {
    // A division outside every selected organization could no longer match anything — drop it.
    const sub = subOrganizations.find(s => s.id === subOrganizationId);
    const keepSub = !sub || values.length === 0 || values.includes(sub.organizationId);
    updateFilters(values, keepSub ? subOrganizationId : '');
  };

  const pageFilters: VulnDrilldownFilters = {
    organizationIds: organizationIds.length ? organizationIds : undefined,
    subOrganizationId: subOrganizationId || undefined,
  };
  const link = (tile: VulnDrilldownFilters) => vulnerabilitiesLink({ ...pageFilters, ...tile });

  const count = (n: number | undefined) => (loading || n === undefined ? '…' : formatCompact(n));
  const full = (n: number | undefined) => (loading || n === undefined ? undefined : n.toLocaleString());
  const pct = (part: number | undefined, whole: number | undefined) =>
    (loading || part === undefined || whole === undefined ? '…' : `${percent(part, whole)}%`);

  const s = loading ? undefined : summary;
  const severityEntries = Object.entries(s?.severities ?? {});
  const notCountedEntries = Object.entries(s?.notCountedBySeverity ?? {});
  const notCounted = s?.notCounted ?? 0;

  const countTile = (label: string, n: number | undefined, icon: ElementType, tone: Tone,
    tile: VulnDrilldownFilters) => (
    <Tile label={label} value={count(n)} fullValue={full(n)} icon={icon} tone={tone} to={link(tile)} />
  );

  return (
    <Page className="orgdash-page">
      <div className="orgdash">
        {(orgOptions.length > 1 || subOrgOptions.length > 0) && (
          <div className="ss-filter-bar">
            {orgOptions.length > 1 && (
              <MultiSelect
                selected={organizationIds}
                onChange={onOrganizationsChange}
                options={orgOptions}
                placeholder={`All ${organizationPlural}`}
              />
            )}
            {subOrgOptions.length > 0 && (
              <SearchableSelect
                value={subOrganizationId}
                onChange={(value) => updateFilters(organizationIds, value)}
                options={subOrgOptions}
                placeholder={`All ${subOrganizationPlural}`}
              />
            )}
          </div>
        )}

        {error ? (
          <div className="orgdash-error" role="alert">{error}</div>
        ) : (
          <>
            <Section title="Vulnerabilities">
              <div className="orgdash-tiles">
                {countTile('Total', s?.total, ListChecks, 'primary', { tracked: true, includeClosed: true })}
                {countTile('Open', s?.open, CircleDot, 'warning', { tracked: true, statusGroup: 'OPEN' })}
                {countTile('Closed', s?.closed, CheckCircle2, 'success', { tracked: true, statusGroup: 'CLOSED' })}
                {countTile('Exceptions', s?.exceptions, ShieldAlert, 'primary',
                  { tracked: true, statusGroup: 'EXCEPTION' })}
                <Tile label="Open %" value={pct(s?.open, s?.total)} icon={Percent} tone="warning" />
              </div>

              {notCounted > 0 && (
                <Link className="orgdash-note" to={link({ tracked: false, includeClosed: true })}>
                  <Info size={18} className="orgdash-note-icon" aria-hidden="true" />
                  <span className="orgdash-note-text">
                    {formatCompact(notCounted)}{' '}
                    {notCounted === 1 ? 'finding is' : 'findings are'} not counted here because their
                    severity has no SLA:{' '}
                    <span className="orgdash-note-breakdown">
                      {notCountedEntries
                        .map(([sev, n]) => `${formatCompact(n)} ${severityLabel(sev)}`)
                        .join(' · ')}
                    </span>
                  </span>
                  <ChevronRight size={16} className="orgdash-note-go" aria-hidden="true" />
                </Link>
              )}
            </Section>

            <Section title="Severity">
              {loading ? (
                <p className="orgdash-empty">Loading…</p>
              ) : severityEntries.length === 0 ? (
                <p className="orgdash-empty">No tracked findings.</p>
              ) : (
                <div className="orgdash-tiles">
                  {severityEntries.map(([sev, n]) => (
                    <Tile
                      key={sev}
                      label={severityLabel(sev)}
                      value={formatCompact(n)}
                      fullValue={n.toLocaleString()}
                      icon={Bug}
                      iconColor={SEVERITY_COLORS[sev as VulnerabilitySeverity] ?? 'var(--text-muted)'}
                      to={link({ tracked: true, includeClosed: true, severities: [sev] })}
                    />
                  ))}
                </div>
              )}
            </Section>

            <Section title="SLA Status" subtitle="open findings">
              <div className="orgdash-tiles">
                {countTile('Within SLA', s?.withinSla, Clock, 'success', { tracked: true, slaState: 'WITHIN' })}
                {countTile('Outside SLA', s?.outsideSla, AlarmClock, 'danger', { tracked: true, slaState: 'OUTSIDE' })}
                <Tile label="Outside SLA %" value={pct(s?.outsideSla, s?.open)} icon={Percent} tone="danger" />
              </div>
            </Section>

            <Section title="Exceptions">
              <div className="orgdash-tiles">
                {countTile('Total', s?.exceptions, ShieldAlert, 'primary', { tracked: true, statusGroup: 'EXCEPTION' })}
                {countTile('Active', s?.exceptionActive, ShieldCheck, 'success',
                  { tracked: true, exceptionState: 'ACTIVE' })}
                {countTile('Expiring', s?.exceptionExpiring, Hourglass, 'warning',
                  { tracked: true, exceptionState: 'EXPIRING' })}
                {countTile('Expired', s?.exceptionExpired, ShieldX, 'danger',
                  { tracked: true, exceptionState: 'EXPIRED' })}
                <Tile label="Exception %" value={pct(s?.exceptions, s?.total)} icon={Percent} tone="primary" />
              </div>
            </Section>
          </>
        )}
      </div>
    </Page>
  );
}
