import { CalendarCheck, CalendarX } from 'lucide-react';
import { plannedDay, formatPlannedDay } from '../utils/plannedDate';
import './PlannedRemediationCell.css';

interface Props {
  plannedRemediationDate?: string | null;
  /** From the server: `planned`, `past`, or null for a closed finding. */
  plannedRemediationState?: 'planned' | 'past' | null;
}

/** The planned remediation date for a list row, colored by the server's state. */
export default function PlannedRemediationCell({ plannedRemediationDate, plannedRemediationState }: Props) {
  const day = plannedDay(plannedRemediationDate);
  if (!day) return <span className="planned-cell planned-cell-empty">—</span>;
  const shown = formatPlannedDay(day);
  if (plannedRemediationState === 'past') {
    return (
      <span className="planned-cell planned-cell-past" title="Planned date passed">
        <CalendarX size={14} aria-hidden="true" />{shown}
      </span>
    );
  }
  if (plannedRemediationState === 'planned') {
    return (
      <span className="planned-cell planned-cell-ok" title={`Planned for ${shown}`}>
        <CalendarCheck size={14} aria-hidden="true" />{shown}
      </span>
    );
  }
  return <span className="planned-cell planned-cell-closed">{shown}</span>;
}
