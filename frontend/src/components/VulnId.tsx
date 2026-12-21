import './VulnId.css';

interface Props {
  value?: string | null;
  className?: string;
}

/** A vulnerability's short unique ID (e.g. VID-12): in the surrounding font, never wrapping. */
export default function VulnId({ value, className }: Props) {
  return <span className={`vuln-id${className ? ` ${className}` : ''}`}>{value || '—'}</span>;
}
