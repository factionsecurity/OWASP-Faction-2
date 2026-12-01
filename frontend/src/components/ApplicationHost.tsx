import './ApplicationHost.css';

interface ApplicationHostProps {
  /** The application's primary address (a URL, server name or host name). */
  primary: string | null | undefined;
  /** How many addresses the application has in total. */
  count: number | null | undefined;
  /** The other addresses, when the row knows them; shown in the +N tooltip. */
  others?: string[];
  /** Render nothing, rather than a dash, when there is no primary address. */
  muted?: boolean;
}

/** The application's primary address as plain text, with a +N marker for the rest. Never a link. */
export default function ApplicationHost({ primary, count, others, muted = false }: ApplicationHostProps) {
  if (!primary) {
    return muted ? null : <span className="application-host-none">—</span>;
  }
  const extra = count && count > 1 ? count - 1 : 0;
  const tooltip = others && others.length > 0 ? others.join('\n') : `${extra} more on the application`;
  return (
    <span className={muted ? 'application-host application-host-muted' : 'application-host'}>
      <span className="application-host-address" title={primary}>{primary}</span>
      {extra > 0 && <span className="application-host-more" title={tooltip}>+{extra}</span>}
    </span>
  );
}
