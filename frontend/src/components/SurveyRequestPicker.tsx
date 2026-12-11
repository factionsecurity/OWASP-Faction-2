import { useEffect } from 'react';
import type { AssessmentSurveyRequest } from '../types';
import Badge from './Badge';
import './SurveyRequestPicker.css';

interface Props {
  requests: AssessmentSurveyRequest[];
  /** Viewport position (fixed) the list opens at, usually just below its trigger. */
  anchor: { top: number; left: number };
  onPick: (request: AssessmentSurveyRequest) => void;
  onClose: () => void;
  /** Class of the trigger element; clicks on it are not treated as "outside" (the trigger toggles itself). */
  triggerSelector?: string;
}

/** Fixed-position list of an assessment's survey requests. Dismissed on outside click, Escape, scroll or resize. */
export default function SurveyRequestPicker({ requests, anchor, onPick, onClose, triggerSelector }: Props) {
  useEffect(() => {
    const onDown = (e: MouseEvent) => {
      const el = e.target as HTMLElement | null;
      const sel = triggerSelector ? `.survey-request-picker, ${triggerSelector}` : '.survey-request-picker';
      if (!el?.closest(sel)) onClose();
    };
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    window.addEventListener('resize', onClose);
    window.addEventListener('scroll', onClose, true);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('resize', onClose);
      window.removeEventListener('scroll', onClose, true);
    };
  }, [onClose, triggerSelector]);

  return (
    <div className="survey-request-picker" style={{ top: anchor.top, left: anchor.left }}>
      {requests.map((r) => (
        <button key={r.id} type="button" className="survey-request-picker-item" onClick={() => onPick(r)}>
          <span>{r.templateName}</span>
          <Badge variant={r.confirmedAt ? 'success' : 'warning'} size="sm">
            {r.confirmedAt ? 'Confirmed' : 'Waiting on owner'}
          </Badge>
        </button>
      ))}
    </div>
  );
}
