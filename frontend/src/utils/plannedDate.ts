// The planned remediation date is a calendar date, not a moment. It is stored and sent as
// `YYYY-MM-DDT00:00:00` and handled as its first ten characters, so no time zone conversion can
// move it to a neighboring day.

const pad = (n: number) => String(n).padStart(2, '0');

/** The viewer's local calendar date as `YYYY-MM-DD`. */
export function localToday(now: Date = new Date()): string {
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/** The `YYYY-MM-DD` part of a stored date-time string, or '' when there is none. */
export function plannedDay(stored?: string | null): string {
  return stored ? stored.slice(0, 10) : '';
}

/** The wire value for a date input's `YYYY-MM-DD`. */
export function plannedDateToWire(day: string): string {
  return `${day}T00:00:00`;
}

/** Formats a `YYYY-MM-DD` day like the table's other date columns, without shifting the day. */
export function formatPlannedDay(day: string): string {
  const [y, m, d] = day.split('-').map(Number);
  if (!y || !m || !d) return day;
  return new Date(y, m - 1, d).toLocaleDateString();
}

/** True when the day is before the viewer's local today. */
export function isPlannedDayPast(day: string, now: Date = new Date()): boolean {
  return day < localToday(now);
}
