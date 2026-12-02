import type { ApplicationUrl } from '../types';

const MAX_ADDRESS_LENGTH = 2048;
// Same patterns as URL_PATTERN and HOST_PATTERN in backend/src/main/java/com/faction/clientportal/service/ApplicationUrls.java.
const URL_PATTERN = new RegExp(
  '^https?://[^\\x00-\\x20\\x7F-\\x9F\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF<>"/?#]+'
    + '(?:[/?#][^\\x00-\\x20\\x7F-\\x9F\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF<>"]*)?$',
  'i');
const HOST_PATTERN = new RegExp('^[._-]*[A-Za-z0-9][A-Za-z0-9._-]*(:[0-9]{1,5})?$');

/**
 * True when the address has the URL form: http:// or https://, a non-empty authority, then an
 * optional remainder, with no whitespace, control characters, <, > or " anywhere. Only such an
 * address is ever rendered as a link.
 */
export function isUrl(address: string | null | undefined): boolean {
  return !!address && URL_PATTERN.test(address.trim());
}

/**
 * Why an address cannot be saved, or null when it is fine. The same rule as the server: the URL
 * form above, or a host name (letters, digits, dot, dash, underscore, at least one letter or
 * digit) with an optional port.
 */
export function addressProblem(address: string): string | null {
  const value = address.trim();
  if (!value) return 'Enter a URL, server name or host name';
  if (value.length > MAX_ADDRESS_LENGTH) return `Address must be ${MAX_ADDRESS_LENGTH} characters or fewer`;
  return isUrl(value) || HOST_PATTERN.test(value) ? null : 'Enter a valid URL, server name or host name';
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
