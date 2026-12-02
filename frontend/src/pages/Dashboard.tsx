import { useEffect, useState } from 'react';
import type { ComponentType } from 'react';
import { Users, Building2, AppWindow, Search } from 'lucide-react';
import { Navigate, useSearchParams } from 'react-router-dom';
import Page from '../components/Page';
import { permissions, isSuperAdmin } from '../utils/permissions';
import './Dashboard.css';
import PentesterDashboard from './PentesterDashboard';
import AppOwnerDashboard from './AppOwnerDashboard';
import ManagerDashboard from './ManagerDashboard';
import VulnerabilityDashboard from './VulnerabilityDashboard';
import OrganizationDashboard from './OrganizationDashboard';
import { authApi } from '../api';
import { getCurrentUser } from '../utils/permissions';
import { usePageTitle } from '../context/PageTitleContext';
import { useTerminology } from '../context/TerminologyContext';

/** One dashboard a user can open from the Dashboard page; several show as tabs. */
interface DashboardView {
  key: string;
  label: string;
  Component: ComponentType;
}

const PENTESTER: DashboardView = { key: 'pentester', label: 'Pentester', Component: PentesterDashboard };
const APP_OWNER: DashboardView = { key: 'app-owner', label: 'App Owner', Component: AppOwnerDashboard };
const OPERATIONAL: DashboardView = { key: 'operational', label: 'Operational', Component: ManagerDashboard };
// Only the Remediation role's landing page — not offered to super admins.
const VULNERABILITIES: DashboardView = { key: 'vulnerabilities', label: 'Vulnerabilities', Component: VulnerabilityDashboard };
const ORGANIZATIONAL_KEY = 'organizational';

// Named for super admins, who were the only ones with tabs when it was introduced; kept so their
// saved choice survives.
const VIEW_STORAGE_KEY = 'superAdminDashboardView';

/**
 * The dashboards this user may open. One renders on its own; several render as tabs, with the
 * open tab kept in the address (`?view=`) so a copied link — including a filtered Organizational
 * Dashboard — opens on the tab it was copied from.
 */
function DashboardViews({ views }: { views: DashboardView[] }) {
  const { setPageTitle } = usePageTitle();
  const [searchParams, setSearchParams] = useSearchParams();
  const requested = searchParams.get('view');
  const saved = localStorage.getItem(VIEW_STORAGE_KEY);
  const view = views.find(v => v.key === requested) ?? views.find(v => v.key === saved) ?? views[0];
  const tabbed = views.length > 1;

  useEffect(() => {
    if (!tabbed || requested === view.key) return;
    setSearchParams(prev => {
      const next = new URLSearchParams(prev);
      next.set('view', view.key);
      return next;
    }, { replace: true });
  }, [tabbed, requested, view.key, setSearchParams]);

  const selectView = (key: string) => {
    if (key === view.key) return;
    localStorage.setItem(VIEW_STORAGE_KEY, key);
    // The title reset in DashboardLayout only fires on route changes — clear the previous
    // dashboard's header title here; the next one sets its own if it has one.
    setPageTitle('');
    // Only the tab stays in the address: the previous tab's filters mean nothing to the next.
    setSearchParams({ view: key });
  };

  const Selected = view.Component;
  return (
    <>
      {tabbed && (
        <div className="dashboard-view-switcher">
          <span className="dashboard-view-label">Dashboard</span>
          {views.map(v => (
            <button
              key={v.key}
              className={`dashboard-view-btn${view.key === v.key ? ' active' : ''}`}
              onClick={() => selectView(v.key)}
            >
              {v.label}
            </button>
          ))}
        </div>
      )}
      <Selected />
    </>
  );
}

export default function Dashboard() {
  const { organizationSingular, organizationPlural } = useTerminology();
  const [roles, setRoles] = useState<string[] | null>(() => getCurrentUser()?.roles ?? null);

  // Sessions created before role names were added to the login response have no
  // roles in localStorage — backfill them from /auth/me once.
  useEffect(() => {
    if (roles !== null) return;
    authApi
      .getMe()
      .then(me => {
        const user = getCurrentUser();
        if (user) {
          localStorage.setItem('user', JSON.stringify({ ...user, roles: me.roles ?? [] }));
        }
        setRoles(me.roles ?? []);
      })
      .catch(() => setRoles([]));
  }, [roles]);

  if (roles === null) return null;

  const authorities = getCurrentUser()?.authorities ?? [];
  // The tab reads "Organizational"; an installation that renames organizations gets its own word
  // (e.g. "Value Stream").
  const orgWord = organizationSingular.trim();
  const organizational: DashboardView = {
    key: ORGANIZATIONAL_KEY,
    label: !orgWord || orgWord.toLowerCase() === 'organization' ? 'Organizational' : orgWord,
    Component: OrganizationDashboard,
  };
  const canViewOrganizational = permissions.canViewOrganizationDashboard(authorities);
  /** The role's own dashboard first, then the Organizational Dashboard for those who may read it. */
  const withOrganizational = (own: DashboardView) => (canViewOrganizational ? [own, organizational] : [own]);

  // Super admins can view every role dashboard; Pentester is the first/default view.
  if (isSuperAdmin(authorities)) {
    return <DashboardViews views={[PENTESTER, APP_OWNER, OPERATIONAL, organizational]} />;
  }

  // Every seeded pentester role — the default one and the scoped Pentester-Team /
  // Pentester-Assessment variants — lands on the pentester dashboard.
  if (roles.some(r => r === 'Pentester' || r.startsWith('Pentester-'))) {
    return <DashboardViews views={withOrganizational(PENTESTER)} />;
  }

  // Remediation roles work findings to closure across assessments rather than running
  // assessments, so the vulnerability dashboard is their landing page. Checked after Pentester:
  // someone holding both is primarily an assessor.
  if (roles.some(r => r === 'Remediation' || r.startsWith('Remediation-'))) {
    return <DashboardViews views={withOrganizational(VULNERABILITIES)} />;
  }

  if (roles.includes('App Owner')) {
    return <DashboardViews views={withOrganizational(APP_OWNER)} />;
  }

  // Admins and users with the manager-dashboard grant land on the Operational Dashboard by
  // default. Those who may also read the Organizational Dashboard get both as tabs here; the
  // rest keep the redirect to the Operational Dashboard's own address.
  if (permissions.canViewManagerDashboard(authorities)) {
    return canViewOrganizational
      ? <DashboardViews views={[OPERATIONAL, organizational]} />
      : <Navigate to="/manager-dashboard" replace />;
  }

  // Anyone else who may read the Organizational Dashboard — organization users above all — lands
  // on it instead of the placeholder below.
  if (canViewOrganizational) {
    return <DashboardViews views={[organizational]} />;
  }

  return (
    <Page className="dashboard-page">
      <div className="stats-grid">
        <div className="stat-card">
          <div className="stat-icon primary">
            <Users size={28} />
          </div>
          <div className="stat-info">
            <p className="stat-label">Total Users</p>
            <p className="stat-value">--</p>
          </div>
        </div>

        <div className="stat-card">
          <div className="stat-icon success">
            <Building2 size={28} />
          </div>
          <div className="stat-info">
            <p className="stat-label">{organizationPlural}</p>
            <p className="stat-value">--</p>
          </div>
        </div>

        <div className="stat-card">
          <div className="stat-icon warning">
            <AppWindow size={28} />
          </div>
          <div className="stat-info">
            <p className="stat-label">Applications</p>
            <p className="stat-value">--</p>
          </div>
        </div>

        <div className="stat-card">
          <div className="stat-icon danger">
            <Search size={28} />
          </div>
          <div className="stat-info">
            <p className="stat-label">Active Assessments</p>
            <p className="stat-value">--</p>
          </div>
        </div>
      </div>

      <div className="dashboard-grid">
        <div className="dashboard-card">
          <h2 className="card-title">Recent Activity</h2>
          <div className="placeholder-content">
            <p className="text-muted">Activity feed will be displayed here</p>
          </div>
        </div>

        <div className="dashboard-card">
          <h2 className="card-title">Quick Actions</h2>
          <div className="placeholder-content">
            <p className="text-muted">Quick action buttons will be displayed here</p>
          </div>
        </div>
      </div>

      <div className="dashboard-card">
        <h2 className="card-title">System Overview</h2>
        <div className="placeholder-content">
          <p className="text-muted">System metrics and charts will be displayed here</p>
        </div>
      </div>
    </Page>
  );
}
