import type { ApplicationUrl } from '../types';

const MAX_ADDRESS_LENGTH = 2048;
const HOST_PATTERN = /^[A-Za-z0-9._-]+(:\d{1,5})?$/;

/** True when the address is an absolute http or https URL (the only kind safe to render as a link). */
export function isUrl(address: string | null | undefined): boolean {
  if (!address) return false;
  try {
    const parsed = new URL(address.trim());
    return (parsed.protocol === 'http:' || parsed.protocol === 'https:') && !!parsed.hostname;
  } catch {
    return false;
  }
}

/**
 * Why an address cannot be saved, or null when it is fine. Mirrors the server rule: an absolute
 * http(s) URL with a host, or a bare host name (letters, digits, dot, dash, underscore) with an
 * optional port.
 */
export function addressProblem(address: string): string | null {
  const value = address.trim();
  if (!value) return 'Enter a URL, server name or host name';
  if (value.length > MAX_ADDRESS_LENGTH) return `Address must be ${MAX_ADDRESS_LENGTH} characters or fewer`;
  if (/^https?:\/\//i.test(value)) {
    return isUrl(value) ? null : 'Enter a valid URL, server name or host name';
  }
  return HOST_PATTERN.test(value) ? null : 'Enter a valid URL, server name or host name';
}

/** The primary entry: the flagged one, else the first. */
export function primaryOf(urls: ApplicationUrl[] | null | undefined): ApplicationUrl | undefined {
  if (!urls || urls.length === 0) return undefined;
  return urls.find((u) => u.primary) ?? urls[0];
}

/** Every entry flagged non-primary except the one at {@code index}. */
export function withPrimary(urls: ApplicationUrl[], index: number): ApplicationUrl[] {
  return urls.map((u, i) => ({ ...u, primary: i === index }));
}

/** Removes an entry; when it was the primary, the first remaining entry takes over. */
export function withoutEntry(urls: ApplicationUrl[], index: number): ApplicationUrl[] {
  const primaryIndex = urls.some((u) => u.primary) ? urls.findIndex((u) => u.primary) : 0;
  const remaining = urls.filter((_, i) => i !== index);
  if (remaining.length === 0) return remaining;
  const newPrimary = index === primaryIndex ? 0 : (index < primaryIndex ? primaryIndex - 1 : primaryIndex);
  return remaining.map((u, i) => ({ ...u, primary: i === newPrimary }));
}

/** Normalizes loaded entries so exactly one is flagged primary (the first when none is). */
export function normalizeUrls(urls: ApplicationUrl[] | null | undefined): ApplicationUrl[] {
  if (!urls || urls.length === 0) return [];
  const primaryIndex = urls.findIndex((u) => u.primary);
  return withPrimary(urls, primaryIndex >= 0 ? primaryIndex : 0);
}

/** Entries with the primary first, the rest in their saved order. */
export function orderedApplicationUrls(urls: ApplicationUrl[] | null | undefined): ApplicationUrl[] {
  const primary = primaryOf(urls);
  if (!urls || !primary) return [];
  return [primary, ...urls.filter((u) => u !== primary)];
}
