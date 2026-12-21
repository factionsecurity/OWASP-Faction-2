import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ElementType, ReactNode } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  AlarmClock, Bug, CheckCircle2, ChevronRight, CircleDot, Clock, Hourglass, Info,
  ListChecks, CalendarCheck, CalendarClock, CalendarX, Percent, ShieldAlert, ShieldCheck, ShieldX, X,
} from 'lucide-react';
import Page from '../components/Page';
import SearchableSelect, { MultiSelect, type SelectOption } from '../components/SearchableSelect';
import { applicationsApi, assessmentTypesApi, organizationDashboardApi, organizationsApi, subOrganizationsApi } from '../api';
import { Input, Select } from '../components';
import type {
  Application, OrganizationDashboard as Summary, OrganizationDashboardConfig, SubOrganization, VulnDrilldownFilters,
} from '../types';
import { useTerminology } from '../context/TerminologyContext';
import { usePageTitle } from '../context/PageTitleContext';
import {
  applicationIdsFromParams, assessmentTypeIdsFromParams, dayEnd, dayStart, openedRangeFromParams,
  organizationIdsFromParams, plausibleDay, vulnerabilitiesLink,
} from '../utils/vulnDrilldown';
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

/** The application picker lists this many at most; typing searches the rest on the server. */
const APP_OPTION_LIMIT = 250;
/** Saved application ids not in the loaded list are looked up by id, up to this many. */
const APP_LOOKUP_LIMIT = 50;

/** `YYYY-MM-DD` in the browser's local time. */
function localDay(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

const RANGE_ALL = 'all';
const RANGE_CUSTOM = 'custom';

/** Quick picks for the opened-date range, computed from the browser's local date. */
const OPENED_PRESETS: { label: string; range: (today: Date) => [string, string] }[] = [
  { label: 'This year', range: t => [localDay(new Date(t.getFullYear(), 0, 1)), localDay(t)] },
  { label: 'Last year', range: t => [
    localDay(new Date(t.getFullYear() - 1, 0, 1)), localDay(new Date(t.getFullYear() - 1, 11, 31))] },
  { label: 'Last 90 days', range: t => [localDay(new Date(t.getFullYear(), t.getMonth(), t.getDate() - 89)), localDay(t)] },
];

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

/**
 * A labeled date input that keeps what is typed. The browser reports partial values while a year is
 * being typed (`0002-03-15`); only an empty or complete, plausible date is committed, so nothing is
 * written to the address (and no request is sent) mid-typing. On blur an unfinished draft reverts
 * to the value in effect; when that value changes elsewhere the draft follows it.
 */
function DateField({ label, value, min, max, onCommit }: {
  label: string; value: string; min?: string; max?: string; onCommit: (value: string) => void;
}) {
  const [draft, setDraft] = useState(value);
  useEffect(() => { setDraft(value); }, [value]);
  return (
    <label className="orgdash-date">
      <span>{label}</span>
      <Input
        type="date"
        value={draft}
        min={min}
        max={max}
        onChange={(e) => {
          const next = e.target.value;
          setDraft(next);
          // A partly filled date (one segment blanked) reports '' with badInput: not a clear.
          if (next === '' && e.target.validity.badInput) return;
          if (next === '' ? value !== '' : plausibleDay(next) && next !== value) onCommit(next);
        }}
        onBlur={(e) => {
          if ((draft !== '' && !plausibleDay(draft)) || e.target.validity.badInput) setDraft(value);
        }}
      />
    </label>
  );
}

/**
 * The width of the used part of a tile grid: from its left edge to the right edge of its right-most
 * tile. On a wide screen the tiles fill only the first columns; wrapped, they fill every column.
 * Re-measured when the grid resizes and when `tileKey` (the tile set) changes. Undefined until
 * measured (the consumer then keeps its natural width).
 */
function useTileRowWidth(tileKey: string) {
  // The element is held in state (a callback ref), so the observer re-attaches whenever the row
  // itself is replaced, e.g. after the error branch unmounted it and a later load mounted a new one.
  const [row, rowRef] = useState<HTMLDivElement | null>(null);
  const [width, setWidth] = useState<number | undefined>(undefined);
  useLayoutEffect(() => {
    if (!row) return;
    const measure = () => {
      const left = row.getBoundingClientRect().left;
      let right = left;
      Array.from(row.children).forEach(c => { right = Math.max(right, c.getBoundingClientRect().right); });
      const next = Math.round((right - left) * 100) / 100;
      setWidth(prev => (prev === next || next <= 0 ? prev : next));
    };
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(row);
    return () => observer.disconnect();
  }, [row, tileKey]);
  return { rowRef, width };
}

function Section({ title, subtitle, action, children }: {
  title: string; subtitle?: string; /** A control beside the title. */ action?: ReactNode; children: ReactNode;
}) {
  return (
    <section className="orgdash-section">
      <div className="orgdash-section-head">
        <h2 className="orgdash-section-title">
          {title}
          {subtitle && <span className="orgdash-section-sub">{subtitle}</span>}
        </h2>
        {action}
      </div>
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
    subOrganizationSingular, subOrganizationPlural, subOrganizationLower, severityLabel, severityOptions,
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
  const applicationIdsKey = searchParams.get('applicationIds') ?? '';
  const applicationIds = useMemo(
    () => applicationIdsFromParams(new URLSearchParams({ applicationIds: applicationIdsKey })),
    [applicationIdsKey],
  );
  const openedFromKey = searchParams.get('openedFrom') ?? '';
  const openedToKey = searchParams.get('openedTo') ?? '';
  // An address value that is not a real YYYY-MM-DD date is ignored.
  const { openedFrom, openedTo } = useMemo(
    () => openedRangeFromParams(new URLSearchParams({ openedFrom: openedFromKey, openedTo: openedToKey })),
    [openedFromKey, openedToKey],
  );
  const severityOpen = searchParams.get('severityOpen') === 'true';

  const [orgOptions, setOrgOptions] = useState<SelectOption[]>([]);
  const [subOrganizations, setSubOrganizations] = useState<SubOrganization[]>([]);
  // Every assessment type, and the ids with findings for the organization selection they were fetched
  // for. `typeData` is undefined until the first answer and again after a failed one (then all types
  // show); while a new request is in flight the previous answer keeps the picker steady.
  const [allTypeOptions, setAllTypeOptions] = useState<SelectOption[]>([]);
  const [typeData, setTypeData] = useState<{ key: string; ids: string[] } | undefined>(undefined);
  const typeReq = useRef(0);
  // Applications: a starter list (narrowed to the selected organizations / sub-organization) that
  // typing re-searches on the server, plus everything seen so far by id, so a selected application
  // keeps its name and its organization when the list moves on.
  const [appOptions, setAppOptions] = useState<SelectOption[]>([]);
  const [appInfo, setAppInfo] = useState<Record<string, Application>>({});
  const [appLoading, setAppLoading] = useState(false);
  const [appQuery, setAppQuery] = useState('');
  const appReq = useRef(0);
  const appLookedUp = useRef(new Set<string>());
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
      .then(r => setAllTypeOptions((r.data ?? []).map(t => (
        { value: t.id, label: t.active ? t.name : `${t.name} (inactive)` }))))
      .catch(() => setAllTypeOptions([]));
    organizationDashboardApi.getConfig()
      .then(r => setConfig(r.data))
      .catch(() => setConfig({ showExceptions: true, showPlannedRemediation: false, exceptionsOverrideSla: true }));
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

  const organizationIdsJoined = organizationIds.join(',');
  const searchApps = (query: string) => {
    const reqId = ++appReq.current;
    setAppQuery(query);
    setAppLoading(true);
    applicationsApi.getAll(0, APP_OPTION_LIMIT, query, '', {
      organizationIds: organizationIds.length ? organizationIds : undefined,
      subOrganizationIds: subOrganizationId ? [subOrganizationId] : undefined,
    })
      .then(r => {
        if (reqId !== appReq.current) return;
        const apps = r.data ?? [];
        setAppOptions(apps.map(a => ({ value: a.id, label: a.name })));
        setAppInfo(prev => ({ ...prev, ...Object.fromEntries(apps.map(a => [a.id, a])) }));
      })
      .catch(() => { if (reqId === appReq.current) setAppOptions([]); })
      .finally(() => { if (reqId === appReq.current) setAppLoading(false); });
  };
  // Reload the list when the organization scope changes (and once on load).
  useEffect(() => {
    searchApps('');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [organizationIdsJoined, subOrganizationId]);

  // Assessment types follow the organization selection: only those with findings in it are offered.
  const typeKey = `${organizationIdsJoined}|${subOrganizationId}`;
  useEffect(() => {
    const reqId = ++typeReq.current;
    organizationDashboardApi.getAssessmentTypeIds({
      organizationIds: organizationIds.length ? organizationIds : undefined,
      subOrganizationId: subOrganizationId || undefined,
    })
      .then(r => { if (reqId === typeReq.current) setTypeData({ key: typeKey, ids: r.data ?? [] }); })
      .catch(() => { if (reqId === typeReq.current) setTypeData(undefined); });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [typeKey]);

  // Saved ids that are not in what has been loaded (a bookmark, or a list too long to hold them)
  // are looked up once by id, so they get a name and an organization.
  useEffect(() => {
    // A total cap for the page visit: ids already looked up count against it.
    const room = Math.max(0, APP_LOOKUP_LIMIT - appLookedUp.current.size);
    const missing = applicationIds.filter(id => !appInfo[id] && !appLookedUp.current.has(id)).slice(0, room);
    missing.forEach(id => {
      appLookedUp.current.add(id);
      applicationsApi.getById(id)
        .then(r => { if (r.data) setAppInfo(prev => ({ ...prev, [id]: r.data! })); })
        .catch(() => { /* stays unknown: shown as a count */ });
    });
  }, [applicationIds, appInfo]);

  useEffect(() => {
    const reqId = ++summaryReq.current;
    setLoading(true);
    setError('');
    organizationDashboardApi.getSummary({
      organizationIds: organizationIds.length ? organizationIds : undefined,
      subOrganizationId: subOrganizationId || undefined,
      assessmentTypeIds: assessmentTypeIds.length ? assessmentTypeIds : undefined,
      applicationIds: applicationIds.length ? applicationIds : undefined,
      openedFrom: dayStart(openedFrom),
      openedTo: dayEnd(openedTo),
    })
      .then(r => { if (reqId === summaryReq.current) setSummary(r.data); })
      .catch((err) => {
        if (reqId !== summaryReq.current) return;
        setSummary(undefined);
        setError(err?.response?.data?.message || 'Failed to load the dashboard.');
      })
      .finally(() => { if (reqId === summaryReq.current) setLoading(false); });
  }, [organizationIds, subOrganizationId, assessmentTypeIds, applicationIds, openedFrom, openedTo]);

  /** Write filters back to the address; a changed field replaces its param, an empty one leaves the address. */
  const updateFilters = (patch: {
    organizationIds?: string[]; subOrganizationId?: string; assessmentTypeIds?: string[]; applicationIds?: string[];
    openedFrom?: string; openedTo?: string; severityOpen?: boolean;
  }) => {
    const next = new URLSearchParams(searchParams);
    const setList = (key: string, values: string[] | undefined) => {
      if (values === undefined) return;
      if (values.length) next.set(key, values.join(','));
      else next.delete(key);
    };
    const setValue = (key: string, value: string | undefined) => {
      if (value === undefined) return;
      if (value) next.set(key, value);
      else next.delete(key);
    };
    setList('organizationIds', patch.organizationIds);
    setValue('subOrganizationId', patch.subOrganizationId);
    setList('assessmentTypeIds', patch.assessmentTypeIds);
    setList('applicationIds', patch.applicationIds);
    setValue('openedFrom', patch.openedFrom);
    setValue('openedTo', patch.openedTo);
    if (patch.severityOpen !== undefined) {
      if (patch.severityOpen) next.set('severityOpen', 'true');
      else next.delete('severityOpen');
    }
    setSearchParams(next, { replace: true });
  };

  /** Applications that cannot match the organizations / sub-organization are dropped; unknown ones are kept. */
  const keepMatchingApps = (ids: string[], orgs: string[], sub: string) => ids.filter(id => {
    const app = appInfo[id];
    if (!app) return true;
    if (orgs.length > 0 && (!app.organizationId || !orgs.includes(app.organizationId))) return false;
    return !sub || app.subOrganizationId === sub;
  });

  const onOrganizationsChange = (values: string[]) => {
    // A division outside every selected organization could no longer match anything — drop it.
    const sub = subOrganizations.find(s => s.id === subOrganizationId);
    const keepSub = !sub || values.length === 0 || values.includes(sub.organizationId);
    const nextSub = keepSub ? subOrganizationId : '';
    updateFilters({
      organizationIds: values, subOrganizationId: nextSub,
      applicationIds: keepMatchingApps(applicationIds, values, nextSub),
    });
  };
  const onSubOrganizationChange = (value: string) =>
    updateFilters({
      subOrganizationId: value,
      applicationIds: keepMatchingApps(applicationIds, organizationIds, value),
    });

  const pageFilters: VulnDrilldownFilters = {
    organizationIds: organizationIds.length ? organizationIds : undefined,
    subOrganizationId: subOrganizationId || undefined,
    assessmentTypeIds: assessmentTypeIds.length ? assessmentTypeIds : undefined,
    applicationIds: applicationIds.length ? applicationIds : undefined,
    openedFrom,
    openedTo,
  };
  const link = (tile: VulnDrilldownFilters) => vulnerabilitiesLink({ ...pageFilters, ...tile });

  const count = (n: number | undefined) => (loading ? '…' : exact(n ?? 0));
  const pct = (part: number | undefined, whole: number | undefined) =>
    (loading ? '…' : `${percent(part ?? 0, whole ?? 0)}%`);

  const s = loading ? undefined : summary;
  const severityCounts: Record<string, number> = (severityOpen ? s?.openSeverities : s?.severities) ?? {};
  const notCountedEntries = Object.entries(s?.notCountedBySeverity ?? {});
  const notCounted = s?.notCounted ?? 0;

  const topTileCount = 4 + (config?.showExceptions ? 1 : 0) + (config?.showPlannedRemediation ? 1 : 0);
  const topRow = useTileRowWidth(String(topTileCount));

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
      onRemove: () => updateFilters({ subOrganizationId: '' }),
    });
  }
  // Selected types that are real but not (yet) among the narrowed options stay listed, so a pending
  // narrowing never turns them into an "unknown" chip.
  const typeOptions = useMemo(() => {
    const offered = typeData ? allTypeOptions.filter(o => typeData.ids.includes(o.value)) : allTypeOptions;
    const extra = allTypeOptions.filter(o => assessmentTypeIds.includes(o.value) && !offered.includes(o));
    return [...offered, ...extra];
  }, [allTypeOptions, typeData, assessmentTypeIds]);
  // Shown whenever assessment types exist at all, even if the narrowed list is empty, so the
  // layout does not shift.
  const showTypePicker = allTypeOptions.length > 0;
  if (!showTypePicker && assessmentTypeIds.length > 0) {
    // The picker is only hidden when no assessment types exist, so no name is known: say how many instead.
    hiddenFilterChips.push({
      key: 'assessmentTypeIds',
      label: `${assessmentTypeIds.length} assessment ${assessmentTypeIds.length === 1 ? 'type' : 'types'} selected`,
      onRemove: () => updateFilters({ assessmentTypeIds: [] }),
    });
  }
  // With the picker showing, ids that are not among the loaded types cannot be shown as selected.
  // They still narrow the numbers, so they get their own removable chip (never a raw id).
  const knownTypeIds = showTypePicker ? assessmentTypeIds.filter(id => allTypeOptions.some(o => o.value === id)) : assessmentTypeIds;
  const unknownTypeIds = showTypePicker ? assessmentTypeIds.filter(id => !knownTypeIds.includes(id)) : [];
  if (unknownTypeIds.length > 0) {
    hiddenFilterChips.push({
      key: 'assessmentTypeIds',
      label: `${unknownTypeIds.length} assessment ${unknownTypeIds.length === 1 ? 'type' : 'types'} selected`,
      onRemove: () => updateFilters({ assessmentTypeIds: knownTypeIds }),
    });
  }

  // Once the answer for the current selection has arrived, selected types with no findings in it are
  // dropped (like applications); never on an in-flight or failed request. Ids that are not types stay.
  const staleTypeIds = typeData && typeData.key === typeKey
    ? assessmentTypeIds.filter(id => allTypeOptions.some(o => o.value === id) && !typeData.ids.includes(id))
    : [];
  const staleTypeKey = staleTypeIds.join(',');
  useEffect(() => {
    if (staleTypeIds.length > 0) {
      updateFilters({ assessmentTypeIds: assessmentTypeIds.filter(id => !staleTypeIds.includes(id)) });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [staleTypeKey]);

  // Applications: the picker is hidden only when the list is empty and nobody is searching (none
  // visible, or the load failed). Ids with no known name are never shown raw — they get a chip.
  const showAppPicker = appOptions.length > 0 || appQuery !== '' || appLoading;
  const knownAppIds = applicationIds.filter(id => appInfo[id]);
  const unknownAppIds = applicationIds.filter(id => !appInfo[id]);
  const appCountLabel = (n: number) => `${n} ${n === 1 ? 'application' : 'applications'} selected`;
  if (!showAppPicker && applicationIds.length > 0) {
    hiddenFilterChips.push({
      key: 'applicationIds', label: appCountLabel(applicationIds.length),
      onRemove: () => updateFilters({ applicationIds: [] }),
    });
  } else if (showAppPicker && unknownAppIds.length > 0) {
    hiddenFilterChips.push({
      key: 'applicationIds', label: appCountLabel(unknownAppIds.length),
      onRemove: () => updateFilters({ applicationIds: knownAppIds }),
    });
  }
  // Selected applications stay in the list even once a search moves away from them.
  const appOptionsShown: SelectOption[] = [
    ...knownAppIds.filter(id => !appOptions.some(o => o.value === id)).map(id => ({ value: id, label: appInfo[id].name })),
    ...appOptions,
  ];

  // The preset whose range is exactly what is in effect today, else none (so the dropdown never
  // claims a range that is not applied).
  const matchedPreset = OPENED_PRESETS.find(p => {
    const [from, to] = p.range(new Date());
    return from === openedFrom && to === openedTo;
  })?.label;
  const rangeIsCustom = !matchedPreset && Boolean(openedFrom || openedTo);
  const activePreset = matchedPreset ?? (rangeIsCustom ? RANGE_CUSTOM : RANGE_ALL);
  const applyPreset = (range: (today: Date) => [string, string]) => {
    const [from, to] = range(new Date());
    updateFilters({ openedFrom: from, openedTo: to });
  };
  const severityName = (sev: string) => (sev === NO_SEVERITY ? 'No severity' : severityLabel(sev));

  return (
    <Page className="orgdash-page">
      <div className="orgdash">
        <div className="orgdash-filters">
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
                onChange={onSubOrganizationChange}
                options={subOrgOptions}
                placeholder={`All ${subOrganizationPlural}`}
              />
            )}
            {showTypePicker && (
              <MultiSelect
                selected={knownTypeIds}
                onChange={(values) => updateFilters({ assessmentTypeIds: [...values, ...unknownTypeIds] })}
                options={typeOptions}
                placeholder="All Assessment Types"
              />
            )}
            {showAppPicker && (
              <MultiSelect
                selected={knownAppIds}
                onChange={(values) => updateFilters({ applicationIds: [...values, ...unknownAppIds] })}
                options={appOptionsShown}
                onQueryChange={searchApps}
                loading={appLoading}
                placeholder="All Applications"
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
          <div className="orgdash-dates">
            <DateField label="Opened from" value={openedFrom ?? ''} max={openedTo}
              onCommit={(v) => updateFilters({ openedFrom: v })} />
            <DateField label="Opened to" value={openedTo ?? ''} min={openedFrom}
              onCommit={(v) => updateFilters({ openedTo: v })} />
            <Select
              className="orgdash-range"
              aria-label="Date range"
              value={activePreset}
              onChange={(e) => {
                const preset = OPENED_PRESETS.find(p => p.label === e.target.value);
                if (preset) applyPreset(preset.range);
                else if (e.target.value === RANGE_ALL) updateFilters({ openedFrom: '', openedTo: '' });
              }}
            >
              <option value={RANGE_ALL}>All</option>
              {OPENED_PRESETS.map(p => <option key={p.label} value={p.label}>{p.label}</option>)}
              {rangeIsCustom && <option value={RANGE_CUSTOM}>Custom</option>}
            </Select>
          </div>
        </div>

        {error ? (
          <div className="orgdash-error" role="alert">{error}</div>
        ) : (
          <>
            <Section title="Vulnerabilities">
              <div className="orgdash-tiles" ref={topRow.rowRef}>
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
                <Link
                  className="orgdash-note"
                  style={topRow.width ? { maxWidth: topRow.width } : undefined}
                  to={link({ tracked: false, includeClosed: true })}>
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

            <Section
              title="Severity"
              action={(
                <label className="form-checkbox-label orgdash-check">
                  <input
                    type="checkbox"
                    className="form-checkbox"
                    checked={severityOpen}
                    onChange={(e) => updateFilters({ severityOpen: e.target.checked })}
                  />
                  <span className="form-checkbox-text">Show only open</span>
                </label>
              )}
            >
              {loading ? (
                <p className="orgdash-empty">Loading…</p>
              ) : (
                <div className="orgdash-tiles">
                  {severityOptions.map(({ value: sev }) => (
                    <Tile
                      key={sev}
                      label={severityLabel(sev)}
                      value={exact(severityCounts[sev] ?? 0)}
                      icon={Bug}
                      iconColor={SEVERITY_COLORS[sev] ?? 'var(--text-muted)'}
                      to={link(severityOpen
                        ? { tracked: true, statusGroup: 'OPEN', severities: [sev] }
                        : { tracked: true, includeClosed: true, severities: [sev] })}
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
