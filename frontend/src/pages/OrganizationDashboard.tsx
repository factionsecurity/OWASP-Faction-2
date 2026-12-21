import { useEffect, useMemo, useRef, useState } from 'react';
import type { ElementType, ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  AlarmClock, Bug, CheckCircle2, ChevronRight, CircleDot, Clock, Hourglass, Info,
  ListChecks, CalendarCheck, CalendarClock, CalendarX, Percent, ShieldAlert, ShieldCheck, ShieldX, X,
} from 'lucide-react';
import Page from '../components/Page';
import SearchableSelect, { MultiSelect, type SelectOption } from '../components/SearchableSelect';
import { assessmentTypesApi, organizationDashboardApi, organizationsApi, subOrganizationsApi } from '../api';
import type {
  OrganizationDashboard as Summary, OrganizationDashboardConfig, SubOrganization, VulnDrilldownFilters, VulnerabilitySeverity,
} from '../types';
import { useTerminology } from '../context/TerminologyContext';
import { usePageTitle } from '../context/PageTitleContext';
import { assessmentTypeIdsFromParams, organizationIdsFromParams, vulnerabilitiesLink } from '../utils/vulnDrilldown';
import { SEVERITY_COLORS } from '../utils/vulnSeverity';
import '../components/DataTable.css';
import './Dashboard.css';
import './OrganizationDashboard.css';

type Tone = 'primary' | 'success' | 'warning' | 'danger';

/** Whole-number share, `0` when there is nothing to divide by. */
function percent(part: number, whole: number): number {
  return whole > 0 ? Math.round((part / whole) * 100) : 0;
}

/** `notCountedBySeverity`'s key for findings with no severity. */
const NO_SEVERITY = 'NONE';

/** An exact count, grouped for the reader's locale ("22,412"); never abbreviated. */
function exact(n: number): string {
  return n.toLocaleString();
}

/**
 * One number on the dashboard. A count tile is a link to exactly the findings it counts; a percent
 * tile (no `to`) is plain. Built on the shared `stat-card` look so it matches the other dashboards.
 */
function Tile({ label, value, icon: Icon, tone, iconColor, to }: {
  label: string;
  value: string;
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
        {/* The value's length sizes its font (see .orgdash-tile .stat-value), so a long exact
            number shrinks to fit the tile instead of spilling out of it. */}
        <p className="stat-value" style={{ '--orgdash-chars': value.length } as React.CSSProperties}>
          {value}
        </p>
      </div>
    </>
  );

  if (!to) return <div className="stat-card orgdash-tile orgdash-tile--static">{body}</div>;
  return (
    <Link
      to={to}
      className="stat-card orgdash-tile orgdash-tile--link"
      aria-label={`${label}: ${value}. View these findings`}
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
  const {
    organizationSingular, organizationPlural, organizationLower, organizationsLower,
    subOrganizationSingular, subOrganizationPlural, subOrganizationLower, severityLabel,
  } = useTerminology();
  const [searchParams, setSearchParams] = useSearchParams();

  // The page lives on the Dashboard page (alone, or as one of its tabs), so it names itself in
  // the top bar: "Organizational Dashboard", or "<their word> Dashboard" where organizations are
  // renamed (e.g. "Value Stream Dashboard").
  const { setPageTitle } = usePageTitle();
  useEffect(() => {
    const word = organizationSingular.trim();
    setPageTitle(!word || word.toLowerCase() === 'organization' ? 'Organizational Dashboard' : `${word} Dashboard`);
  }, [organizationSingular, setPageTitle]);
  const organizationIdsKey = searchParams.get('organizationIds') ?? '';
  const organizationIds = useMemo(
    () => organizationIdsFromParams(new URLSearchParams({ organizationIds: organizationIdsKey })),
    [organizationIdsKey],
  );
  const subOrganizationId = searchParams.get('subOrganizationId') || '';
  const assessmentTypeIdsKey = searchParams.get('assessmentTypeIds') ?? '';
  const assessmentTypeIds = useMemo(
    () => assessmentTypeIdsFromParams(new URLSearchParams({ assessmentTypeIds: assessmentTypeIdsKey })),
    [assessmentTypeIdsKey],
  );

  const [orgOptions, setOrgOptions] = useState<SelectOption[]>([]);
  const [subOrganizations, setSubOrganizations] = useState<SubOrganization[]>([]);
  const [typeOptions, setTypeOptions] = useState<SelectOption[]>([]);
  // What the dashboard shows. Undefined until it arrives, so neither optional part flashes in and
  // out; if it cannot be loaded the defaults apply.
  const [config, setConfig] = useState<OrganizationDashboardConfig | undefined>(undefined);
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
    assessmentTypesApi.getAll(0, 1000)
      .then(r => setTypeOptions((r.data ?? []).map(t => (
        { value: t.id, label: t.active ? t.name : `${t.name} (inactive)` }))))
      .catch(() => setTypeOptions([]));
    organizationDashboardApi.getConfig()
      .then(r => setConfig(r.data))
      .catch(() => setConfig({ showExceptions: true, showPlannedRemediation: false, exceptionsTrackedAsOpen: false }));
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
      assessmentTypeIds: assessmentTypeIds.length ? assessmentTypeIds : undefined,
    })
      .then(r => { if (reqId === summaryReq.current) setSummary(r.data); })
      .catch((err) => {
        if (reqId !== summaryReq.current) return;
        setSummary(undefined);
        setError(err?.response?.data?.message || 'Failed to load the dashboard.');
      })
      .finally(() => { if (reqId === summaryReq.current) setLoading(false); });
  }, [organizationIds, subOrganizationId, assessmentTypeIds]);

  /** Write the filters back to the address; an empty filter leaves the address. */
  const updateFilters = (nextOrgIds: string[], nextSubOrgId: string, nextTypeIds: string[] = assessmentTypeIds) => {
    const next = new URLSearchParams(searchParams);
    if (nextOrgIds.length) next.set('organizationIds', nextOrgIds.join(','));
    else next.delete('organizationIds');
    if (nextSubOrgId) next.set('subOrganizationId', nextSubOrgId);
    else next.delete('subOrganizationId');
    if (nextTypeIds.length) next.set('assessmentTypeIds', nextTypeIds.join(','));
    else next.delete('assessmentTypeIds');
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
    assessmentTypeIds: assessmentTypeIds.length ? assessmentTypeIds : undefined,
  };
  const link = (tile: VulnDrilldownFilters) => vulnerabilitiesLink({ ...pageFilters, ...tile });

  const count = (n: number | undefined) => (loading || n === undefined ? '…' : exact(n));
  const pct = (part: number | undefined, whole: number | undefined) =>
    (loading || part === undefined || whole === undefined ? '…' : `${percent(part, whole)}%`);

  const s = loading ? undefined : summary;
  const severityEntries = Object.entries(s?.severities ?? {});
  const notCountedEntries = Object.entries(s?.notCountedBySeverity ?? {});
  const notCounted = s?.notCounted ?? 0;

  const plannedTotalTile: VulnDrilldownFilters = { tracked: true, statusGroup: 'OPEN', remediationPlan: 'any' };

  const countTile = (label: string, n: number | undefined, icon: ElementType, tone: Tone,
    tile: VulnDrilldownFilters) => (
    <Tile label={label} value={count(n)} icon={icon} tone={tone} to={link(tile)} />
  );

  // A shared link can carry a filter whose picker is hidden here (one organization visible, no
  // sub-organizations, or a list that failed to load). Say what narrowed the numbers anyway, as a
  // removable chip — by name when it is known, never as a raw id.
  const showOrgPicker = orgOptions.length > 1;
  const showSubOrgPicker = subOrgOptions.length > 0;
  const hiddenFilterChips: { key: string; label: string; onRemove: () => void }[] = [];
  if (!showOrgPicker && organizationIds.length > 0) {
    const names = organizationIds.map(id => orgOptions.find(o => o.value === id)?.label);
    const label = names.every(Boolean)
      ? `${names.length === 1 ? organizationSingular : organizationPlural}: ${names.join(', ')}`
      : `${organizationIds.length} ${organizationIds.length === 1 ? organizationLower : organizationsLower} selected`;
    hiddenFilterChips.push({ key: 'organizationIds', label, onRemove: () => onOrganizationsChange([]) });
  }
  if (!showSubOrgPicker && subOrganizationId) {
    const name = subOrganizations.find(o => o.id === subOrganizationId)?.name;
    hiddenFilterChips.push({
      key: 'subOrganizationId',
      label: name ? `${subOrganizationSingular}: ${name}` : `1 ${subOrganizationLower} selected`,
      onRemove: () => updateFilters(organizationIds, ''),
    });
  }
  const showTypePicker = typeOptions.length > 0;
  if (!showTypePicker && assessmentTypeIds.length > 0) {
    // The picker is only hidden when no types loaded, so no name is known: say how many instead.
    hiddenFilterChips.push({
      key: 'assessmentTypeIds',
      label: `${assessmentTypeIds.length} assessment ${assessmentTypeIds.length === 1 ? 'type' : 'types'} selected`,
      onRemove: () => updateFilters(organizationIds, subOrganizationId, []),
    });
  }
  // With the picker showing, ids that are not among the loaded types cannot be shown as selected.
  // They still narrow the numbers, so they get their own removable chip (never a raw id).
  const knownTypeIds = showTypePicker ? assessmentTypeIds.filter(id => typeOptions.some(o => o.value === id)) : assessmentTypeIds;
  const unknownTypeIds = showTypePicker ? assessmentTypeIds.filter(id => !knownTypeIds.includes(id)) : [];
  if (unknownTypeIds.length > 0) {
    hiddenFilterChips.push({
      key: 'assessmentTypeIds',
      label: `${unknownTypeIds.length} assessment ${unknownTypeIds.length === 1 ? 'type' : 'types'} selected`,
      onRemove: () => updateFilters(organizationIds, subOrganizationId, knownTypeIds),
    });
  }
  const severityName = (sev: string) => (sev === NO_SEVERITY ? 'No severity' : severityLabel(sev));

  return (
    <Page className="orgdash-page">
      <div className="orgdash">
        {(showOrgPicker || showSubOrgPicker || showTypePicker || hiddenFilterChips.length > 0) && (
          <div className="ss-filter-bar">
            {showOrgPicker && (
              <MultiSelect
                selected={organizationIds}
                onChange={onOrganizationsChange}
                options={orgOptions}
                placeholder={`All ${organizationPlural}`}
              />
            )}
            {showSubOrgPicker && (
              <SearchableSelect
                value={subOrganizationId}
                onChange={(value) => updateFilters(organizationIds, value)}
                options={subOrgOptions}
                placeholder={`All ${subOrganizationPlural}`}
              />
            )}
            {showTypePicker && (
              <MultiSelect
                selected={knownTypeIds}
                onChange={(values) => updateFilters(organizationIds, subOrganizationId, [...values, ...unknownTypeIds])}
                options={typeOptions}
                placeholder="All Assessment Types"
              />
            )}
            {hiddenFilterChips.length > 0 && (
              <div className="filter-chips orgdash-filter-chips">
                {hiddenFilterChips.map(chip => (
                  <span key={chip.key} className="filter-chip">
                    {chip.label}
                    <button
                      type="button"
                      className="filter-chip-remove"
                      onClick={chip.onRemove}
                      aria-label={`Remove ${chip.label} filter`}
                    >
                      <X size={13} />
                    </button>
                  </span>
                ))}
              </div>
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
                {config?.showExceptions && countTile('Exceptions', s?.exceptions, ShieldAlert, 'primary',
                  { tracked: true, statusGroup: 'EXCEPTION' })}
                {config?.showPlannedRemediation && countTile('Planned Remediation', s?.plannedTotal, CalendarClock,
                  'primary', plannedTotalTile)}
                <Tile label="Open %" value={pct(s?.open, s?.total)} icon={Percent} tone="warning" />
              </div>

              {notCounted > 0 && (
                <Link className="orgdash-note" to={link({ tracked: false, includeClosed: true })}>
                  <Info size={18} className="orgdash-note-icon" aria-hidden="true" />
                  <span className="orgdash-note-text">
                    {exact(notCounted)}{' '}
                    {notCounted === 1
                      ? 'finding is not counted here because its severity has no SLA:'
                      : 'findings are not counted here because their severity has no SLA:'}{' '}
                    <span className="orgdash-note-breakdown">
                      {notCountedEntries
                        .map(([sev, n]) => `${exact(n)} ${severityName(sev)}`)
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
                      value={exact(n)}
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

            {config?.showPlannedRemediation && (
              <Section title="Planned Remediation" subtitle="open findings">
                <div className="orgdash-tiles">
                  {countTile('Total Planned', s?.plannedTotal, CalendarClock, 'primary', plannedTotalTile)}
                  {countTile('Within Planned Date', s?.plannedWithin, CalendarCheck, 'success',
                    { tracked: true, statusGroup: 'OPEN', remediationPlan: 'planned' })}
                  {countTile('Outside Planned Date', s?.plannedOutside, CalendarX, 'danger',
                    { tracked: true, statusGroup: 'OPEN', remediationPlan: 'past' })}
                  <Tile label="Outside Planned Date %" value={pct(s?.plannedOutside, s?.plannedTotal)}
                    icon={Percent} tone="danger" />
                </div>
              </Section>
            )}

            {config?.showExceptions && (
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
            )}
          </>
        )}
      </div>
    </Page>
  );
}
