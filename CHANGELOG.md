# Changelog

Notable changes to OWASP Faction 2, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Every release is also tagged and published on the [releases
page](https://github.com/factionsecurity/OWASP-Faction-2/releases). Security
fixes are called out under a **Security** heading here and, where a
vulnerability was reported against a released version, in a [security
advisory](https://github.com/factionsecurity/OWASP-Faction-2/security/advisories).

## [Unreleased]

### Added
- The installer now starts Faction and, once the first start finishes, replaces
  the passwords of the built-in `admin` and `pentest` accounts with random ones,
  which it prints once. Installs no longer run with the published `admin123`.
  It also stops if the machine already holds another install's database: every
  install shares the same volume names, so a second one would pair new secrets
  with the old data and lock it out.
- `reset-password.sh` gives an account a new random password from the install
  directory, for a forgotten password or a locked-out account. It also clears a
  sign-in lockout, re-enables a disabled account, and switches an SSO account
  back to password sign-in. It works on the database directly, so it needs no
  sign-in.
- A vulnerability can carry a planned remediation date and a remediation plan.
  Internal users set them in the vulnerability panel once the finding is open;
  everyone who can see the finding sees them. The Vulnerabilities list has a
  Planned Remediation column that marks dates that are on track or have passed,
  and a Remediation plan filter for findings with no planned date, a planned
  date, or a date that has passed.
- A version check, as in Faction 1: once per page load the browser reports the
  running version and edition to `api.factionsecurity.com`, and the footer
  shows "New version available" when the server says there is one. The
  request's `Referer` header carries the origin the app is served from, never
  the page path; nothing else is sent. The shipped nginx config allows that one host in `connect-src`;
  a deployment with its own content security policy needs to do the same.
- An Organizational Dashboard for external organization users, app owners and
  staff who can read all vulnerabilities: totals by status, a severity
  breakdown, how many open findings are inside or outside their SLA, and how
  many exceptions are active, expiring or expired. Every number opens the
  Vulnerabilities list filtered to exactly those findings. It lives on the
  Dashboard page: organization users land on it, and app owners and staff get
  it as a tab beside their own dashboard. Only findings whose severity has an SLA in their assessment's workflow
  are counted; the rest are shown as "not counted", by severity, so the totals
  always add up. It can be filtered by application and by the date a finding
  was opened (with quick picks for this year, last year and the last 90 days),
  and the Severity section has a Show only open option; the Vulnerabilities
  page honors all of these from a tile's link.
- The Vulnerabilities list, its summary and its CSV export can be filtered by
  counted or not counted, open / closed / under exception, within or outside
  SLA, exception active / expiring / expired, and sub-organization. The list
  page reads these from its address and shows each as a removable chip.
- A first-run installer (`install.sh`) that checks prerequisites, pulls the
  published images, and generates `.env` secrets with `openssl rand`
  ([#17](https://github.com/factionsecurity/OWASP-Faction-2/pull/17),
  [#19](https://github.com/factionsecurity/OWASP-Faction-2/pull/19)).
- Scheduling: assessor availability, a findable Create button, and a readable
  calendar ([#18](https://github.com/factionsecurity/OWASP-Faction-2/pull/18)).
- A published security policy, code of conduct, changelog, and CodeQL static
  analysis over both languages — see
  [documentation/openssf-best-practices.md](documentation/openssf-best-practices.md).
- Applications: the URL list also holds server names and host names, and one
  entry is the primary. The primary is shown in the Applications list
  (**Host / URL**), the Applications list search matches any entry, and CSV
  sync accepts entries without a title, with the first entry as the primary.
  New entries are validated by the API (an `http`/`https` URL or a host name),
  and duplicate addresses are rejected.
- **User access log and user activity log**, as the *User access* and *User
  activity* tabs of the **Logs** page. The access log records every sign-in,
  failed sign-in and sign-out: who, how they signed in, why a sign-in failed,
  the IP address and the browser. The activity log records one row per
  successful change, whether made in the app, with an API key or (enterprise)
  over MCP or by replying to a notification email: the real user who made it,
  the role they were viewing the app as, what changed, and the IP address.
  Secrets and comment text are never stored. Both are filtered by date (UTC
  days) and user — the access log also by event, the activity log by record
  type and summary text — and export the filtered rows as CSV (up to 50,000
  rows; cells a spreadsheet would run as a formula are defused).
- **One log retention setting**, at the top of the Logs page (1–3650 days,
  default 30), for the user access and user activity logs and, in the
  enterprise edition, the AI request and MCP logs. A nightly job removes
  entries older than it.
- **Application CSV uploads are checked before anything is written.** An
  extension can ask the uploader to confirm status changes first. A file must
  name each application once. The confirmation is a wide dialog whose tables
  scroll, and a refused upload shows its reason as a warning at the top.
- **Extension points for application lifecycle.** An extension can react to a
  status change, make an application read-only, permanently delete an
  application together with its assessments, findings, files and participants
  (reporting what it removed), add lifecycle rules to a CSV format, be told
  which applications a file did not mention (and retire them, or refuse the
  upload with the wording of the acknowledgement that overrides the refusal),
  declare which fields a blank cell clears, and let an upload still update an
  application it has made read-only. The Applications page and Assessment Config accept extra tabs,
  and the application screens have slots for lifecycle controls.
- Two permissions, `applications:decommission` and `applications:purge`, can be
  granted to roles. Core does not check them itself, so they take effect only
  with an extension that uses them.
- The Vulnerabilities page has a sortable Updated column, so the most recently
  changed vulnerabilities can be brought to the top.
- The Organizational Dashboard can be filtered by assessment type, next to the
  organization and sub-organization filters (the Vulnerabilities page honors it
  too). A new Organizational Dashboard tab in Assessment Config has three
  switches: show or hide the Exceptions section and tile; show a Planned
  Remediation section and tile (open findings with a planned remediation date,
  how many are within or outside it, and the percentage outside); and
  Exceptions override SLA tracking. That last switch is on by default, which
  keeps how exceptions work today: an exception takes a finding out of the open
  and SLA counts and extends its due date to the exception's expiry. Turned off,
  an exception no longer changes how a finding is tracked: the finding still
  counts as open and within or outside its SLA, still appears in the remediation
  queue and the approaching and past-due emails, and the exception still shows
  in the tables. With every switch at its default nothing changes.
  The assessment type filter only offers the types that have findings in the
  selected organizations and sub-organization.
- Every vulnerability gets a unique, permanent Vulnerability ID, such as
  `VID-12`: a prefix plus a running number. A Super Admin sets the prefix on the
  new Vulnerability IDs tab in Assessment Config. The ID is the first column of
  the vulnerability tables and lists (the Vulnerabilities page, an assessment's
  vulnerability list, application detail, assessment history, vulnerability
  alerts, the App Owner dashboard, the Retests page, the Pentester dashboard's
  retests and the retest activity log) and is shown at the top of every
  vulnerability view (the vulnerability panel, the retest page, the assessment's
  vulnerability edit form, Schedule Retest and peer review), so findings with
  the same name are easy to tell apart. Every vulnerability search matches it;
  the Vulnerabilities page and the top-bar search also match the Tracking ID.
  It is the first column of the vulnerability CSV exports, a `${vulnId}` variable in report templates, and a `displayId`
  property in the SARIF and CycloneDX exports. It is never editable; a new
  vulnerability's Tracking ID defaults to it and can still be overridden.

### Changed
- Scheduled jobs skip applications an extension has made read-only.
- **Fits laptop screens.** On screens 1600px wide or less (such as 1366×768 and
  1280×720 business laptops) text and the menu, top bar and table controls are
  slightly smaller, so lists and dashboards fit without scrolling sideways.
  Larger monitors look as before.
- Every list keeps its Actions column pinned to the right edge, so the row
  buttons stay in view even when a wide table scrolls.
- Long names, URLs and application, assessment and organization names in
  tables stay on one line and end in "…"; hover to see the full text. Rows are
  back to a normal height.
- The page title and breadcrumb shorten instead of pushing search,
  notifications and the user menu off the screen (this was broken on
  assessment pages even on large monitors).
- The vulnerability summary cards are shorter and stay on one row; the
  Operational dashboard keeps four tiles per row with no tile left on its own;
  filter bars stay on one line at 1366px wide; Scheduling's status chips get a
  row of their own; Assessment Config's Types & Categories tab no longer
  scrolls sideways; event titles in narrow calendars (such as beside the retest
  form) stay on one line.

### Fixed
- A vulnerability with a retest an app owner has requested can be scheduled
  straight from the vulnerability: its button now reads "Schedule Requested
  Retest" and opens the schedule page on that request, instead of being
  greyed out until you found it in the remediation queue.
- Release images are published as multi-architecture manifests covering
  `linux/amd64` and `linux/arm64`, so one tag serves an Intel server and an
  Apple Silicon laptop ([#16](https://github.com/factionsecurity/OWASP-Faction-2/pull/16)).

### Upgrade notes
- Existing vulnerabilities are numbered from `VID-1` on upgrade, oldest first.
  Any blank Tracking ID is filled with the vulnerability's new ID. Deleted
  vulnerabilities are numbered too, so the visible numbering has gaps. Numbers
  are never handed out again, even after an application is purged.
- The MCP log was kept for 90 days. It now follows the shared log retention setting, which defaults to 30 days. Raise the setting before upgrading, or MCP entries older than 30 days are removed on the first night.
- The IP address in the user access and activity logs is read from the
  request headers named in `CLIENT_IP_HEADERS` (comma-separated, in order),
  falling back to the connection's own address. The default, `X-Real-IP`,
  suits the bundled nginx on its own. Behind another proxy set the header it
  sends: `CF-Connecting-IP` for Cloudflare, `X-Forwarded-For` for most load
  balancers. Only name headers your proxy overwrites, or a visitor can choose
  the address recorded for them. See `.env.example`.
- The name on a failed sign-in is recorded with only its first and last
  characters (`j...m`), because people type passwords into the username box.
  Successful sign-ins and sign-outs show the full name.

### Security
- No security fixes in this range.

## [2.0.1] — 2026-09-06

### Fixed
- One version string reaches both Docker Hub and the UI footer, instead of a
  `v`-prefixed tag and an unprefixed one drifting apart
  ([#15](https://github.com/factionsecurity/OWASP-Faction-2/pull/15)).
- The release workflow uses the Docker Hub secret names the repository
  actually has ([#14](https://github.com/factionsecurity/OWASP-Faction-2/pull/14)).

### Security
- No security fixes in this release.

## 2.0.0 — 2026-08-30

First release of the Faction 2 line (not separately tagged; it is the history
leading to 2.0.1): a Spring Boot API and React frontend,
published as two Docker images and run with `docker compose`.

### Added
- **Assessments** — scheduling, checklists, surveys, notebooks, campaigns, and
  a calendar view.
- **Findings** — CVSS scoring, a reusable default-vulnerability library, OWASP
  Top 10 categories, exceptions, comments, and evidence attachments.
- **Peer review** — a review queue with tracked changes and diffs.
- **Retests** — scheduling, activity logs, and per-stage remediation tracking.
- **Reporting** — DOCX templates through a visual designer, rendered to DOCX
  and PDF, with `${pageBreak}` and `${assetLocation}` template variables.
- **AI assistance** — bring your own provider (OpenAI, Anthropic, Azure
  OpenAI, OpenRouter, or any OpenAI-compatible endpoint), with PII
  anonymisation before anything leaves the network.
- **Extensions** — a JAR-based App Store SDK for hooking into vulnerability,
  report, and assessment events.
- **Notifications** — in-app and email, with per-user preferences, reply by
  email, and unsubscribe.
- Mermaid diagrams, content templates, rich paste, and code blocks in the rich
  text editor.
- Per-installation naming for severities and organizations
  ([#8](https://github.com/factionsecurity/OWASP-Faction-2/pull/8),
  [#10](https://github.com/factionsecurity/OWASP-Faction-2/pull/10)).

### Security
- Every endpoint makes an explicit authorization decision, enforced by
  `EndpointAuthorizationArchitectureTest` — the build fails when one does not.
- Disabling a user now actually terminates their access
  ([#4](https://github.com/factionsecurity/OWASP-Faction-2/pull/4)).
- A 500 leaking behaviour to unrestricted callers listing sub-organizations is
  fixed ([#9](https://github.com/factionsecurity/OWASP-Faction-2/pull/9)).
- Platform hardening across image lifecycle and admin configuration
  ([#6](https://github.com/factionsecurity/OWASP-Faction-2/pull/6)).

[Unreleased]: https://github.com/factionsecurity/OWASP-Faction-2/compare/2.0.1...HEAD
[2.0.1]: https://github.com/factionsecurity/OWASP-Faction-2/releases/tag/2.0.1
