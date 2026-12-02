import './ApplicationHost.css';

interface ApplicationHostProps {
  /** The application's primary address (a URL, server name or host name). */
  primary: string | null | undefined;
  /** How many addresses the application has in total. */
  count: number | null | undefined;
  /** The other addresses, shown in the +N tooltip. */
  others?: string[];
}

/** The application's primary address as plain text, with a +N marker for the rest. Never a link. */
export default function ApplicationHost({ primary, count, others }: ApplicationHostProps) {
  if (!primary) {
    return <span className="application-host-none">—</span>;
  }
  const extra = count && count > 1 ? count - 1 : 0;
  return (
    <span className="application-host">
      <span className="application-host-address" title={primary}>{primary}</span>
      {extra > 0 && <span className="application-host-more" title={others?.join('\n')}>+{extra}</span>}
    </span>
  );
}
