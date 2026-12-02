import { CalendarCheck, CalendarX } from 'lucide-react';
import { plannedDay, formatPlannedDay, isPlannedDayPast } from '../utils/plannedDate';
import './PlannedRemediationCell.css';

interface Props {
  plannedRemediationDate?: string | null;
  closedAt?: string | null;
}

/** The planned remediation date for a list row: on track, passed, or muted once the finding is closed. */
export default function PlannedRemediationCell({ plannedRemediationDate, closedAt }: Props) {
  const day = plannedDay(plannedRemediationDate);
  if (!day) return <span className="planned-cell planned-cell-empty">—</span>;
  const shown = formatPlannedDay(day);
  if (closedAt) return <span className="planned-cell planned-cell-closed">{shown}</span>;
  if (isPlannedDayPast(day)) {
    return (
      <span className="planned-cell planned-cell-past" title="Planned date passed">
        <CalendarX size={14} aria-hidden="true" />{shown}
      </span>
    );
  }
  return (
    <span className="planned-cell planned-cell-ok" title={`Planned for ${shown}`}>
      <CalendarCheck size={14} aria-hidden="true" />{shown}
    </span>
  );
}
