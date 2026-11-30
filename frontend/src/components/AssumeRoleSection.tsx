import { useEffect, useMemo, useRef, useState } from 'react';
import { Eye } from 'lucide-react';
import { assumeRoleApi } from '../api';
import type { AssumeRoleOptions, Organization, SubOrganization } from '../types';
import {
  applyAssumption, canAssume, describeAssumed, getAssumed, resumeSuperAdmin,
} from '../utils/assumeRole';
import { Button, ErrorMessage, FormGroup, FormLabel } from '.';
import SearchableSelect from './SearchableSelect';
import './AssumeRoleSection.css';

/** Profile card: pick a role (and, for client roles, an organization) to view the app as. */
export default function AssumeRoleSection() {
  const allowed = canAssume();
  const assumed = getAssumed();

  const [options, setOptions] = useState<AssumeRoleOptions | null>(null);
  const [loadError, setLoadError] = useState('');
  const [roleId, setRoleId] = useState('');
  const [orgId, setOrgId] = useState('');
  const [orgs, setOrgs] = useState<Organization[]>([]);
  const [orgsLoading, setOrgsLoading] = useState(false);
  const [subId, setSubId] = useState('');
  const [subs, setSubs] = useState<SubOrganization[]>([]);
  const [subsLoading, setSubsLoading] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [resuming, setResuming] = useState(false);
  const [error, setError] = useState('');
  // Latest-wins guard so a slow earlier search cannot overwrite a newer one.
  const orgSeq = useRef(0);

  useEffect(() => {
    if (!allowed) return;
    let cancelled = false;
    assumeRoleApi.options()
      .then((o) => { if (!cancelled) setOptions(o); })
      .catch((e) => {
        if (!cancelled) setLoadError(e?.response?.data?.message || 'Could not load the roles you can view as.');
      });
    return () => { cancelled = true; };
  }, [allowed]);

  const role = options?.roles.find((r) => r.id === roleId);
  const external = !!role?.externalRole;

  const searchOrgs = (query: string) => {
    const seq = ++orgSeq.current;
    setOrgsLoading(true);
    assumeRoleApi.organizations(query)
      .then((res) => { if (seq === orgSeq.current) setOrgs(res.data ?? []); })
      .catch(() => { if (seq === orgSeq.current) setOrgs([]); })
      .finally(() => { if (seq === orgSeq.current) setOrgsLoading(false); });
  };

  // Organizations are only needed once an external role is chosen.
  useEffect(() => {
    if (external) searchOrgs('');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [external]);

  useEffect(() => {
    setSubId('');
    setSubs([]);
    if (!external || !orgId) return;
    let cancelled = false;
    setSubsLoading(true);
    assumeRoleApi.subOrganizations(orgId)
      .then((res) => { if (!cancelled) setSubs(res.data ?? []); })
      .catch(() => { if (!cancelled) setSubs([]); })
      .finally(() => { if (!cancelled) setSubsLoading(false); });
    return () => { cancelled = true; };
  }, [orgId, external]);

  const roleOptions = useMemo(
    () => (options?.roles ?? []).map((r) => ({ value: r.id, label: r.name })), [options]);
  const orgOptions = useMemo(
    () => orgs.map((o) => ({ value: o.id, label: o.name })), [orgs]);
  const subOptions = useMemo(
    () => subs.map((s) => ({ value: s.id, label: s.name })), [subs]);

  if (!allowed) return null;

  const run = async (body: { roleId: string; organizationId?: string | null; subOrganizationId?: string | null }) => {
    setError('');
    setSubmitting(true);
    try {
      applyAssumption(await assumeRoleApi.assume(body));
    } catch (e: any) {
      setError(e?.response?.data?.message || 'Could not switch role.');
      setSubmitting(false);
    }
  };

  const handleAssume = () => {
    run({
      roleId,
      organizationId: external ? orgId : null,
      subOrganizationId: external && subId ? subId : null,
    });
  };

  const handleResume = async () => {
    setResuming(true);
    await resumeSuperAdmin();
  };

  const recent = (options?.recent ?? []).slice(0, 3);
  const canSubmit = !!role && (!external || !!orgId) && !submitting;

  return (
    <section className="profile-card assume-role">
      <h2 className="profile-card-title">
        <Eye size={16} />
        Change role
      </h2>

      {assumed && (
        <div className="assume-role-current">
          <span>Currently viewing as <strong>{describeAssumed(assumed)}</strong></span>
          <Button variant="secondary" size="sm" onClick={handleResume} disabled={resuming}>
            Resume super admin role
          </Button>
        </div>
      )}

      {loadError && <ErrorMessage>{loadError}</ErrorMessage>}

      {!loadError && (
        <>
          {recent.length > 0 && (
            <div className="assume-role-recent">
              <span className="assume-role-recent-label">Recent</span>
              <div className="assume-role-recent-list">
                {recent.map((r, i) => (
                  <Button
                    key={`${r.roleId}-${r.organizationId ?? ''}-${r.subOrganizationId ?? ''}-${i}`}
                    variant="secondary"
                    size="sm"
                    disabled={submitting}
                    onClick={() => run({
                      roleId: r.roleId,
                      organizationId: r.organizationId ?? null,
                      subOrganizationId: r.subOrganizationId ?? null,
                    })}
                  >
                    {describeAssumed(r)}
                  </Button>
                ))}
              </div>
            </div>
          )}

          <FormGroup>
            <FormLabel htmlFor="assume-role-role">Role</FormLabel>
            <SearchableSelect
              id="assume-role-role"
              className="ss-wrap--block"
              value={roleId}
              onChange={(v) => { setRoleId(v); setOrgId(''); setError(''); }}
              options={roleOptions}
              placeholder="Select a role"
              loading={options === null}
              showClear={false}
            />
          </FormGroup>

          {external && (
            <>
              <FormGroup>
                <FormLabel htmlFor="assume-role-org">Organization</FormLabel>
                <SearchableSelect
                  id="assume-role-org"
                  className="ss-wrap--block"
                  value={orgId}
                  onChange={(v) => { setOrgId(v); setError(''); }}
                  options={orgOptions}
                  placeholder="Select an organization"
                  onQueryChange={searchOrgs}
                  loading={orgsLoading}
                  showClear={false}
                />
              </FormGroup>
              <FormGroup>
                <FormLabel htmlFor="assume-role-sub">Sub-organization (optional)</FormLabel>
                <SearchableSelect
                  id="assume-role-sub"
                  className="ss-wrap--block"
                  value={subId}
                  onChange={setSubId}
                  options={subOptions}
                  placeholder="Any (whole organization)"
                  loading={subsLoading}
                  disabled={!orgId}
                />
              </FormGroup>
            </>
          )}

          {error && <ErrorMessage>{error}</ErrorMessage>}

          <div className="assume-role-actions">
            <Button onClick={handleAssume} disabled={!canSubmit}>
              {submitting ? 'Switching…' : 'Assume role'}
            </Button>
          </div>
        </>
      )}
    </section>
  );
}
