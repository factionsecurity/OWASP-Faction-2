/**
 * The version check: once per page load the browser tells the Faction version server which
 * version and edition this install runs, and learns whether a newer release exists. It is the
 * same call Faction 1 makes from its footer. The request carries a Referer header holding this
 * install's origin only (scheme, host and port — never the page path, which can contain record
 * ids), so the server can tell installs apart. Nothing else is sent — no user, organization or
 * finding data — though the server, like any, sees the browser's IP address.
 */
const VERSION_CHECK_URL = 'https://api.factionsecurity.com/api/version';

export const RELEASES_URL = 'https://github.com/factionsecurity/OWASP-Faction-2/releases';

export type VersionCheckEdition = 'core' | 'enterprise';

let pending: Promise<boolean> | null = null;

/**
 * Resolves true when the server says a newer version is available. The request is made once per
 * page load however many times this is called; any failure (offline, blocked, bad reply) resolves
 * false so the app never notices.
 */
export function checkVersion(version: string, edition: VersionCheckEdition): Promise<boolean> {
  if (!pending) {
    const params = new URLSearchParams({
      version: version.replace(/^v/, ''),
      edition,
      ts: String(Date.now()),
    });
    pending = fetch(`${VERSION_CHECK_URL}?${params.toString()}`, {
      credentials: 'omit',
      // Origin only. Set explicitly so the header is the same whatever Referrer-Policy the
      // deployment serves the app with, and so the page path is never included.
      referrerPolicy: 'strict-origin',
    })
      .then(resp => resp.json())
      .then(json => json?.update === true)
      .catch(() => false);
  }
  return pending;
}
