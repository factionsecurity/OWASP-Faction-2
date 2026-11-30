import { useEffect, useMemo, useRef, useState } from 'react';
import { Eye } from 'lucide-react';
import { assumeRoleApi } from '../api';
import type { AssumeRoleOptions, Organization, SubOrganization } from '../types';
import {
  applyAssumption, canAssume, describeAssumed, getAssumed, resumeSuperAdmin,
} from '../utils/assumeRole';
import { Button, ErrorMessage, FormGroup, FormLabel } from '.';
import SearchableSelect from './SearchableSelect';
import { useTerminology } from '../context/TerminologyContext';
import './AssumeRoleSection.css';

/** Profile card: pick a role (and, for client roles, an organization) to view the app as. */
export default function AssumeRoleSection() {
  const {
    organizationSingular, subOrganizationSingular, organizationLower, organizationsLower,
    subOrganizationsLower, organizationArticle,
  } = useTerminology();
  const allowed = canAssume();
  const assumed = getAssumed();

  const [options, setOptions] = useState<AssumeRoleOptions | null>(null);
  const [loadError, setLoadError] = useState('');
  const [roleId, setRoleId] = useState('');
  const [orgId, setOrgId] = useState('');
  const [orgs, setOrgs] = useState<Organization[]>([]);
  const [orgName, setOrgName] = useState('');
  const [orgsLoading, setOrgsLoading] = useState(false);
  const [orgsError, setOrgsError] = useState('');
  const [subId, setSubId] = useState('');
  const [subs, setSubs] = useState<SubOrganization[]>([]);
  const [subName, setSubName] = useState('');
  const [subsLoading, setSubsLoading] = useState(false);
  const [subsError, setSubsError] = useState(false);
  const [subsRetry, setSubsRetry] = useState(0);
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
      .then((res) => { if (seq === orgSeq.current) { setOrgs(res.data ?? []); setOrgsError(''); } })
      .catch(() => {
        if (seq === orgSeq.current) setOrgsError(`Could not load ${organizationsLower}. Try searching again.`);
      })
      .finally(() => { if (seq === orgSeq.current) setOrgsLoading(false); });
  };

  // Organizations are only needed once an external role is chosen.
  useEffect(() => {
    if (external) searchOrgs('');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [external]);

  useEffect(() => {
    setSubId('');
    setSubName('');
    setSubs([]);
    setSubsError(false);
    // A superseded load never reaches its `finally`, so every run settles the flag itself.
    setSubsLoading(false);
    if (!external || !orgId) return;
    let cancelled = false;
    setSubsLoading(true);
    assumeRoleApi.subOrganizations(orgId)
      .then((res) => { if (!cancelled) setSubs(res.data ?? []); })
      .catch(() => { if (!cancelled) setSubsError(true); })
      .finally(() => { if (!cancelled) setSubsLoading(false); });
    return () => { cancelled = true; };
  }, [orgId, external, subsRetry]);

  const roleOptions = useMemo(
    () => (options?.roles ?? []).map((r) => ({ value: r.id, label: r.name })), [options]);
  // The chosen entry is always an option, so its name survives a search that no longer lists it.
  const orgOptions = useMemo(() => {
    const list = orgs.map((o) => ({ value: o.id, label: o.name }));
    if (orgId && !list.some((o) => o.value === orgId)) list.unshift({ value: orgId, label: orgName });
    return list;
  }, [orgs, orgId, orgName]);
  const subOptions = useMemo(() => {
    const list = subs.map((s) => ({ value: s.id, label: s.name }));
    if (subId && !list.some((o) => o.value === subId)) list.unshift({ value: subId, label: subName });
    return list;
  }, [subs, subId, subName]);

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
    try {
      await resumeSuperAdmin();
    } catch {
      setResuming(false);
    }
  };

  const recent = (options?.recent ?? []).slice(0, 3);
  const canSubmit = !!role && (!external || (!!orgId && !subsError && !subsLoading)) && !submitting;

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
                <FormLabel htmlFor="assume-role-org">{organizationSingular}</FormLabel>
                <SearchableSelect
                  id="assume-role-org"
                  className="ss-wrap--block"
                  value={orgId}
                  onChange={(v) => {
                    setOrgId(v);
                    setOrgName(orgOptions.find((o) => o.value === v)?.label ?? '');
                    setError('');
                  }}
                  options={orgOptions}
                  placeholder={`Select ${organizationArticle} ${organizationLower}`}
                  onQueryChange={searchOrgs}
                  loading={orgsLoading}
                  showClear={false}
                />
                {orgsError && <ErrorMessage>{orgsError}</ErrorMessage>}
              </FormGroup>
              <FormGroup>
                <FormLabel htmlFor="assume-role-sub">{subOrganizationSingular} (optional)</FormLabel>
                <SearchableSelect
                  id="assume-role-sub"
                  className="ss-wrap--block"
                  value={subId}
                  onChange={(v) => {
                    setSubId(v);
                    setSubName(subOptions.find((o) => o.value === v)?.label ?? '');
                  }}
                  options={subOptions}
                  placeholder={`Any (whole ${organizationLower})`}
                  loading={subsLoading}
                  disabled={!orgId}
                />
                {subsError && (
                  <>
                    <ErrorMessage>Could not load {subOrganizationsLower} for this {organizationLower}.</ErrorMessage>
                    <Button variant="secondary" size="sm" onClick={() => setSubsRetry((n) => n + 1)}>
                      Retry
                    </Button>
                  </>
                )}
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
