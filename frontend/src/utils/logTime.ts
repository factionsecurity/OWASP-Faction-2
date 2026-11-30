/**
 * The log APIs send `LocalDateTime` values in UTC with no zone suffix. `new Date("2026-11-30T09:00:00")`
 * reads such a string as the viewer's local time, which shifts every entry by their UTC offset, so a
 * zoneless value is read as UTC (suffix `Z`) and then shown in the viewer's locale and zone.
 */
export function formatLogTime(iso?: string | null): string {
  if (!iso) return '—';
  const hasZone = /(Z|[+-]\d{2}:?\d{2})$/i.test(iso);
  const d = new Date(hasZone ? iso : `${iso}Z`);
  return isNaN(d.getTime()) ? iso : d.toLocaleString();
}

/** Saves a blob the browser already holds (an export fetched with the bearer token). */
export function saveBlob(blob: Blob, filename: string): void {
  const url = window.URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  window.URL.revokeObjectURL(url);
}
