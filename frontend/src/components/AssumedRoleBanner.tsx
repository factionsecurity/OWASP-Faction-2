import { Link } from 'react-router-dom';
import { useState } from 'react';
import { Button } from '.';
import { describeAssumed, getAssumed, resumeSuperAdmin } from '../utils/assumeRole';
import './AssumedRoleBanner.css';

/** Sticky strip shown above the top bar for as long as an administrator is viewing as another role. */
export default function AssumedRoleBanner() {
  const assumed = getAssumed();
  const [resuming, setResuming] = useState(false);
  if (!assumed) return null;

  return (
    <div className="assumed-banner" role="status">
      <span className="assumed-banner-text">
        Viewing as {describeAssumed(assumed)}{assumed.readOnly ? ' · read-only' : ''}
      </span>
      <div className="assumed-banner-actions">
        <Link to="/account/profile" className="assumed-banner-link">Change</Link>
        <Button
          variant="secondary"
          size="sm"
          disabled={resuming}
          onClick={async () => {
            setResuming(true);
            try {
              await resumeSuperAdmin();
            } catch {
              setResuming(false);
            }
          }}
        >
          Resume super admin role
        </Button>
      </div>
    </div>
  );
}
