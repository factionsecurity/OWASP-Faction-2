import type {
  VulnDrilldownFilters, VulnStatusGroup, VulnSlaState, VulnExceptionState, VulnRemediationPlanFilter,
} from '../types';

// The address params the Vulnerabilities page understands, shared by the dashboard (which builds
// links) and the page (which reads them). Values are upper case and case-sensitive on the server,
// which answers an unknown one with a 400 — so anything parsed from an address is validated here.
export const STATUS_GROUPS: VulnStatusGroup[] = ['OPEN', 'CLOSED', 'EXCEPTION'];
export const SLA_STATES: VulnSlaState[] = ['WITHIN', 'OUTSIDE'];
export const EXCEPTION_STATES: VulnExceptionState[] = ['ACTIVE', 'EXPIRING', 'EXPIRED'];
export const REMEDIATION_PLAN_FILTERS: VulnRemediationPlanFilter[] = ['none', 'planned', 'past', 'any'];

/** Keep `value` only if it is one of `allowed`; anything else (including null) becomes undefined. */
function oneOf<T extends string>(value: string | null | undefined, allowed: readonly T[]): T | undefined {
  return allowed.find(a => a === value);
}

/** Split a comma-joined list param into trimmed, non-empty entries. */
function listParam(value: string | null): string[] {
  return (value ?? '').split(',').map(s => s.trim()).filter(Boolean);
}

/** Read the four tracking filters and the sub-organization from an address; unknown values are dropped. */
export function trackingFiltersFromParams(params: URLSearchParams): Pick<
  VulnDrilldownFilters, 'tracked' | 'statusGroup' | 'slaState' | 'exceptionState' | 'remediationPlan' | 'subOrganizationId'
> {
  const tracked = params.get('tracked');
  return {
    tracked: tracked === 'true' ? true : tracked === 'false' ? false : undefined,
    statusGroup: oneOf(params.get('statusGroup'), STATUS_GROUPS),
    slaState: oneOf(params.get('slaState'), SLA_STATES),
    exceptionState: oneOf(params.get('exceptionState'), EXCEPTION_STATES),
    remediationPlan: oneOf(params.get('remediationPlan'), REMEDIATION_PLAN_FILTERS),
    subOrganizationId: params.get('subOrganizationId') || undefined,
  };
}

/** Organization ids from `organizationIds=<id>[,<id>]`. */
export function organizationIdsFromParams(params: URLSearchParams): string[] {
  return listParam(params.get('organizationIds'));
}

/** Assessment type ids from `assessmentTypeIds=<id>[,<id>]`. */
export function assessmentTypeIdsFromParams(params: URLSearchParams): string[] {
  return listParam(params.get('assessmentTypeIds'));
}

/** Application ids from `applicationIds=<id>[,<id>]`. */
export function applicationIdsFromParams(params: URLSearchParams): string[] {
  return listParam(params.get('applicationIds'));
}

/** `date` if it is a real calendar date written `YYYY-MM-DD`, otherwise undefined. */
export function validDay(date: string | null | undefined): string | undefined {
  if (!date || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return undefined;
  const [y, m, d] = date.split('-').map(Number);
  // setFullYear, not the Date constructor, which maps years 0-99 to 1900-1999.
  const parsed = new Date(2000, 0, 1);
  parsed.setFullYear(y, m - 1, d);
  return parsed.getFullYear() === y && parsed.getMonth() === m - 1 && parsed.getDate() === d ? date : undefined;
}

/**
 * A complete date a person could mean (a real `YYYY-MM-DD` with year 1000 or later). A date input
 * reports `0002-03-15` while a year is still being typed; that is real but not plausible.
 */
export function plausibleDay(date: string | null | undefined): string | undefined {
  const day = validDay(date);
  return day && Number(day.slice(0, 4)) >= 1000 ? day : undefined;
}

/** The opened-date range from `openedFrom` / `openedTo` (`YYYY-MM-DD`); an invalid value is ignored. */
export function openedRangeFromParams(params: URLSearchParams): { openedFrom?: string; openedTo?: string } {
  return { openedFrom: validDay(params.get('openedFrom')), openedTo: validDay(params.get('openedTo')) };
}

/** A day as the API's inclusive lower bound (the server rejects a bare date). */
export const dayStart = (day: string | undefined): string | undefined => (day ? `${day}T00:00:00` : undefined);
/** A day as the API's inclusive upper bound. */
export const dayEnd = (day: string | undefined): string | undefined => (day ? `${day}T23:59:59` : undefined);

/** Severities from `severities=<NAME>[,<NAME>]`, restricted to the severities the page offers. */
export function severitiesFromParams(params: URLSearchParams, allowed: readonly string[]): string[] {
  return listParam(params.get('severities')).filter(s => allowed.includes(s));
}

/** `includeClosed=false` hides closed findings; anything else keeps the page's default (shown). */
export function showClosedFromParams(params: URLSearchParams): boolean {
  return params.get('includeClosed') !== 'false';
}

/** The `/vulnerabilities` address for a set of filters. Empty fields are omitted; arrays are comma-joined. */
export function vulnerabilitiesLink(filters: VulnDrilldownFilters): string {
  const q = new URLSearchParams();
  const set = (key: string, value: string | boolean | undefined) => {
    if (value !== undefined && value !== '') q.set(key, String(value));
  };
  set('tracked', filters.tracked);
  set('statusGroup', filters.statusGroup);
  set('slaState', filters.slaState);
  set('exceptionState', filters.exceptionState);
  set('remediationPlan', filters.remediationPlan);
  if (filters.organizationIds?.length) q.set('organizationIds', filters.organizationIds.join(','));
  set('subOrganizationId', filters.subOrganizationId);
  if (filters.assessmentTypeIds?.length) q.set('assessmentTypeIds', filters.assessmentTypeIds.join(','));
  if (filters.applicationIds?.length) q.set('applicationIds', filters.applicationIds.join(','));
  set('openedFrom', filters.openedFrom);
  set('openedTo', filters.openedTo);
  if (filters.severities?.length) q.set('severities', filters.severities.join(','));
  if (filters.includeClosed) q.set('includeClosed', 'true');
  const qs = q.toString();
  return qs ? `/vulnerabilities?${qs}` : '/vulnerabilities';
}
