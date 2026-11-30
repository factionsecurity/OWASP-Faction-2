import { assumeRoleApi } from '../api';
import type { AssumedRole, AssumeRoleResponse } from '../types';

/**
 * Client-side half of "view as another role".
 *
 * While a role is assumed, `token`/`user` hold the assumed pair and the administrator's
 * original pair is set aside under `superAdminToken`/`superAdminUser`. Resuming puts the
 * original pair back. Every read here tolerates a missing or malformed value and answers
 * "not assumed" rather than throwing.
 */

const TOKEN = 'token';
const USER = 'user';
const SET_ASIDE_TOKEN = 'superAdminToken';
const SET_ASIDE_USER = 'superAdminUser';

function read(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function readJson(key: string): Record<string, unknown> | null {
  const raw = read(key);
  if (!raw) return null;
  try {
    const parsed: unknown = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

function remove(...keys: string[]): void {
  for (const key of keys) {
    try {
      localStorage.removeItem(key);
    } catch {
      /* storage unavailable: nothing to clear */
    }
  }
}

/** The active view's assumed role, from `user.assumed`, or null when not assuming. */
export function getAssumed(): AssumedRole | null {
  const assumed = readJson(USER)?.assumed;
  if (!assumed || typeof assumed !== 'object') return null;
  const a = assumed as AssumedRole;
  return typeof a.roleId === 'string' ? a : null;
}

export function isAssumed(): boolean {
  return getAssumed() !== null;
}

/** The administrator's own token: the set-aside one while assuming, else the active one. */
export function originalToken(): string | null {
  return read(SET_ASIDE_TOKEN) ?? read(TOKEN);
}

/** True when the original (not the assumed) user holds `super_admin`. */
export function canAssume(): boolean {
  const original = readJson(SET_ASIDE_USER) ?? readJson(USER);
  const authorities = original?.authorities;
  return Array.isArray(authorities) && authorities.includes('super_admin');
}

/** Switch to the assumed session and reload at the dashboard root. */
export function applyAssumption(r: AssumeRoleResponse): void {
  // Set aside the original pair only on the first assume; assuming again from an
  // assumed view must not overwrite it with the assumed pair.
  if (read(SET_ASIDE_TOKEN) === null) {
    const token = read(TOKEN);
    const user = read(USER);
    if (token !== null) localStorage.setItem(SET_ASIDE_TOKEN, token);
    if (user !== null) localStorage.setItem(SET_ASIDE_USER, user);
  }
  const original = readJson(SET_ASIDE_USER) ?? {};
  localStorage.setItem(TOKEN, r.token);
  localStorage.setItem(USER, JSON.stringify({
    id: original.id ?? '',
    username: r.username,
    authorities: r.authorities,
    roles: r.assumed.roleName ? [r.assumed.roleName] : [],
    isInternal: r.isInternal,
    assumed: r.assumed,
  }));
  window.location.assign('/');
}

/** Drop the set-aside pair (used wherever the session itself is dropped). */
export function clearAssumption(): void {
  remove(SET_ASIDE_TOKEN, SET_ASIDE_USER);
}

/** Leave the assumed view: tell the server, restore the original pair, reload. */
export async function resumeSuperAdmin(): Promise<void> {
  try {
    await assumeRoleApi.resume();
  } catch (e) {
    const status = (e as { response?: { status?: number } })?.response?.status;
    if (status === 401) {
      // The original token has expired: nothing to restore.
      remove(TOKEN, USER);
      clearAssumption();
      window.dispatchEvent(new Event('logout'));
      window.location.assign('/login');
      return;
    }
    // Any other failure (network, 5xx): the log row is not worth trapping the user in a view.
  }
  const token = read(SET_ASIDE_TOKEN);
  const user = read(SET_ASIDE_USER);
  if (token === null || user === null) {
    // Nothing valid to restore: leaving the assumed view in place would strand the user.
    remove(TOKEN, USER);
    clearAssumption();
    window.dispatchEvent(new Event('logout'));
    window.location.assign('/login');
    return;
  }
  localStorage.setItem(TOKEN, token);
  localStorage.setItem(USER, user);
  clearAssumption();
  window.location.assign('/');
}

/** "Role", "Role — Organization" or "Role — Organization / Sub-organization". */
export function describeAssumed(a: AssumedRole): string {
  let text = a.roleName ?? 'Deleted role';
  if (a.organizationName) {
    text += ` — ${a.organizationName}`;
    if (a.subOrganizationName) text += ` / ${a.subOrganizationName}`;
  }
  return text;
}
