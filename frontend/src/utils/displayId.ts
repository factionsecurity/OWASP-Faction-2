/**
 * Orders Vulnerability IDs (e.g. VID-9 before VID-10) by their trailing number, then by full text.
 * Blank or null values sort last.
 */
export function compareDisplayIds(a?: string | null, b?: string | null): number {
  const aBlank = !a;
  const bBlank = !b;
  if (aBlank || bBlank) return aBlank === bBlank ? 0 : aBlank ? 1 : -1;
  const na = trailingNumber(a as string);
  const nb = trailingNumber(b as string);
  if (na !== nb) {
    if (na === null) return 1;
    if (nb === null) return -1;
    return na - nb;
  }
  return (a as string).localeCompare(b as string);
}

function trailingNumber(s: string): number | null {
  const m = /(\d+)\s*$/.exec(s);
  return m ? Number(m[1]) : null;
}

/** `applyClientSort` comparators entry for a client-sorted table's `displayId` sort key. */
export const DISPLAY_ID_COMPARATORS = {
  displayId: (a: unknown, b: unknown) => compareDisplayIds(a as string | null, b as string | null),
};
