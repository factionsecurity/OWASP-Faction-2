import { useState, useEffect } from 'react';
import { BrowserRouter as Router, Routes, Route, Navigate, useParams } from 'react-router-dom';
import { PageTitleProvider } from './context/PageTitleContext';
import { authApi } from './api';
import { getCurrentUser } from './utils/permissions';
import { clearAssumption } from './utils/assumeRole';
import Toast from './components/Toast';
import { BrandingProvider } from './context/BrandingContext';
import { EditionProvider } from './context/EditionContext';
import { TerminologyProvider } from './context/TerminologyContext';
import { WorkflowsProvider } from './context/WorkflowsContext';
import UpgradeDialog from './components/UpgradeDialog';
import { PaidFeature } from './components/PaidFeature';
import { SsoConfig, BrandingPage, InboundEmailConfigPage, AvailabilityAdminPage, UserConfigPage } from '@enterprise';
import Login from './components/Login';
import ForgotPassword from './pages/ForgotPassword';
import ResetPassword from './pages/ResetPassword';
import DashboardLayout from './components/DashboardLayout';
import ProtectedRoute from './components/ProtectedRoute';
import Dashboard from './pages/Dashboard';
import MentionsPage from './pages/MentionsPage';
import Users from './pages/Users';
import Teams from './pages/Teams';
import ManagerDashboard from './pages/ManagerDashboard';
import OrganizationDashboard from './pages/OrganizationDashboard';
import Roles from './pages/Roles';
import MyApiKeys from './pages/MyApiKeys';
import ProfilePage from './pages/ProfilePage';
import AssessmentConfig from './pages/AssessmentConfig';
import PasswordPolicyPage from './pages/PasswordPolicyPage';
import DefaultVulnerabilities from './pages/DefaultVulnerabilities';
import DefaultVulnerabilityForm from './pages/DefaultVulnerabilityForm';
import Organizations from './pages/Organizations';
import OrganizationEdit from './pages/OrganizationEdit';
import Applications from './pages/Applications';
import ApplicationEdit from './pages/ApplicationEdit';
import ReportDesigner from './pages/ReportDesigner';
import Engagements from './pages/Engagements';
import CreateAssessment from './pages/CreateAssessment';
import Assessments from './pages/Assessments';
import AssessmentDetail from './pages/AssessmentDetail';
import PeerReviewQueue from './pages/PeerReviewQueue';
import PeerReviewEditor from './pages/PeerReviewEditor';
import VulnerabilitiesPage from './pages/VulnerabilitiesPage';
import OrgConfig from './pages/OrgConfig';
import RetestsPage from './pages/RetestsPage';
import RetestDetailPage from './pages/RetestDetailPage';
import ScheduleRetestPage from './pages/ScheduleRetestPage';
import RemediationPage from './pages/RemediationPage';
import EmailConfigPage from './pages/EmailConfigPage';
import EmailNotificationsPage from './pages/EmailNotificationsPage';
import AppStore from './pages/AppStore';
import UnsubscribePage from './pages/UnsubscribePage';
import AiConfigPage from './pages/AiConfigPage';
import ContentTemplates from './pages/ContentTemplates';
import Logs from './pages/Logs';
import ApplicationIdConfig from './pages/ApplicationIdConfig';

/**
 * Your Assessments, remounted per assessment type, so switching types starts from a fresh view
 * instead of carrying over the previous type's filters, sort and paging.
 */
function AssessmentsForType() {
  const { typeId } = useParams<{ typeId?: string }>();
  return <Assessments key={typeId ?? 'all'} />;
}

function App() {
  const [isAuthenticated, setIsAuthenticated] = useState(false);
  const [loading, setLoading] = useState(true);
  const [readOnlyToast, setReadOnlyToast] = useState<{ message: string; key: number } | null>(null);

  // The API interceptor announces a refused write under a client-role view; show it here.
  useEffect(() => {
    const onReadOnly = (e: Event) => {
      const message = (e as CustomEvent<string>).detail;
      setReadOnlyToast({ message, key: Date.now() });
    };
    window.addEventListener('assume-role:read-only', onReadOnly);
    return () => window.removeEventListener('assume-role:read-only', onReadOnly);
  }, []);

  // Another tab assumed or resumed a role: its token is now ours too, so reload onto it.
  useEffect(() => {
    const onStorage = (e: StorageEvent) => {
      if (e.key === 'token') window.location.reload();
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  useEffect(() => {
    const isTokenExpired = (token: string): boolean => {
      try {
        const payload = JSON.parse(atob(token.split('.')[1]));
        return typeof payload.exp === 'number' && payload.exp * 1000 < Date.now();
      } catch {
        return true;
      }
    };

    const checkAuth = () => {
      const token = localStorage.getItem('token');
      if (!token || isTokenExpired(token)) {
        localStorage.removeItem('token');
        localStorage.removeItem('user');
        clearAssumption();
        setIsAuthenticated(false);
      } else {
        setIsAuthenticated(true);
      }
      setLoading(false);
    };

    checkAuth();

    // Re-check when the tab regains focus (catches expiry while backgrounded)
    window.addEventListener('focus', checkAuth);
    // Listen for storage changes (including logout from other tabs)
    window.addEventListener('storage', checkAuth);
    // Custom event for logout from same tab
    window.addEventListener('logout', checkAuth);

    return () => {
      window.removeEventListener('focus', checkAuth);
      window.removeEventListener('storage', checkAuth);
      window.removeEventListener('logout', checkAuth);
    };
  }, []);

  // Sessions that signed in before the login response carried the internal-user flag have
  // no `isInternal` in localStorage, so internal-only controls would stay hidden until the
  // next sign-in. Backfill it once from /auth/me rather than making people log out.
  useEffect(() => {
    if (!isAuthenticated) return;
    const stored = getCurrentUser();
    if (!stored || stored.isInternal !== undefined) return;
    authApi.getMe()
      .then(me => {
        const current = getCurrentUser();
        if (current) {
          localStorage.setItem('user', JSON.stringify({
            ...current, isInternal: me.isInternal ?? false, assumed: me.assumed }));
        }
      })
      .catch(() => { /* the API is the real gate; a missing flag only hides a control */ });
  }, [isAuthenticated]);

  const handleLoginSuccess = () => {
    setIsAuthenticated(true);
  };

  if (loading) {
    return (
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        minHeight: '100vh',
        color: 'var(--text-muted)'
      }}>
        Loading...
      </div>
    );
  }

  // Router and everything inside it, split out so it can be wrapped in WorkflowsProvider
  // only once a session is authenticated (see the comment on the return below).
  const content = (
    <>
    <UpgradeDialog />
    {readOnlyToast && (
      <Toast key={readOnlyToast.key} message={readOnlyToast.message} variant="warning"
             onDone={() => setReadOnlyToast(null)} />
    )}
    <Router>
      <Routes>
        <Route
          path="/login"
          element={
            isAuthenticated ? (
              <Navigate to="/dashboard" replace />
            ) : (
              <Login onLoginSuccess={handleLoginSuccess} />
            )
          }
        />

        <Route path="/forgot-password" element={<ForgotPassword />} />
        <Route path="/reset-password" element={<ResetPassword />} />

        <Route
          path="/"
          element={
            isAuthenticated ? (
              <Navigate to="/dashboard" replace />
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/dashboard"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <Dashboard />
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/mentions"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <MentionsPage />
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/users"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewUsers">
                  <Users />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/account/profile"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProfilePage />
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/account/api-keys"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canManageOwnApiKeys">
                  <MyApiKeys />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/teams"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewTeams">
                  <Teams />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/manager-dashboard"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewManagerDashboard">
                  <ManagerDashboard />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/organization-dashboard"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewOrganizationDashboard">
                  <OrganizationDashboard />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/roles"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewRoles">
                  <Roles />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/password-policy"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canManageAssessmentWorkflow">
                  <PasswordPolicyPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/assessment-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAssessmentConfig">
                  <AssessmentConfig />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/default-vulnerabilities"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewDefaultVulnerabilities">
                  <DefaultVulnerabilities />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/default-vulnerabilities/new"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canCreateDefaultVulnerabilities">
                  <DefaultVulnerabilityForm />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/default-vulnerabilities/:id/edit"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canEditDefaultVulnerabilities">
                  <DefaultVulnerabilityForm />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/report-designer"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewReportDesigner">
                  <ReportDesigner />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/organizations"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewOrganizations">
                  <Organizations />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/organizations/:id/edit"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canEditOrganizations">
                  <OrganizationEdit />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/applications"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewApplications">
                  <Applications />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/applications/:id/edit"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canEditApplications">
                  <ApplicationEdit />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/assessments"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAssessments">
                  <AssessmentsForType />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        {/* One assessment type's assessments — the same page, locked to that type. The route
            resolves whether or not the sidebar offers it, so a bookmark still lands somewhere
            sensible once the menu is switched off again. */}
        <Route
          path="/assessments/type/:typeId"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAssessments">
                  <AssessmentsForType />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/assessments/:id"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAssessments">
                  <AssessmentDetail />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/peer-review"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <PeerReviewQueue />
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/peer-reviews/:reviewId"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <PeerReviewEditor />
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/vulnerabilities"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewVulnerabilities">
                  <VulnerabilitiesPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/retests"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewRetests">
                  <RetestsPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/retests/schedule"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canScheduleRetests">
                  <ScheduleRetestPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/retests/:id"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewRetests">
                  <RetestDetailPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/scheduling"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewEngagement">
                  <Engagements />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/scheduling/create"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewEngagement">
                  <CreateAssessment />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/scheduling/edit/:id"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewEngagement">
                  <CreateAssessment />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />


        {/* Remediation alerts, one page per kind. The bare path is the old single queue; bookmarks and
            the due-date digest email still link there, so it lands on Vuln Alerts. */}
        <Route path="/remediation" element={<Navigate to="/remediation/vulnerabilities" replace />} />
        <Route
          path="/remediation/vulnerabilities"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewRemediation">
                  <RemediationPage kind="VULNERABILITY" />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />
        <Route
          path="/remediation/retests"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewRemediation">
                  <RemediationPage kind="RETEST" />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/org-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewOrgConfig">
                  <OrgConfig />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/sso-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewSsoConfig">
                  <PaidFeature
                    feature="sso"
                    title="Single Sign-On"
                    description="Sign-in through SAML 2.0 or OpenID Connect, with accounts provisioned from your identity provider."
                  >
                    <SsoConfig />
                  </PaidFeature>
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/email-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewSsoConfig">
                  <EmailConfigPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        {/* Public: reached from an email link, so it must work without a session. */}
        <Route path="/unsubscribe" element={<UnsubscribePage />} />

        <Route
          path="/branding"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewSsoConfig">
                  <PaidFeature
                    feature="branding"
                    title="Custom Branding"
                    description="Replace the shipped logos, sign-in backgrounds and favicon with your own."
                  >
                    <BrandingPage />
                  </PaidFeature>
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/user-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewOrgConfig">
                  <PaidFeature
                    feature="user_fields"
                    title="User Config"
                    description="Custom fields recorded on each user, set by whoever can edit that user."
                  >
                    <UserConfigPage />
                  </PaidFeature>
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/availability"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAvailabilityAdmin">
                  <PaidFeature
                    feature="team_scheduling"
                    title="Availability"
                    description="Scheduling blocks such as code freezes and shutdowns, and the holiday calendars that mark people out of office by region."
                  >
                    <AvailabilityAdminPage />
                  </PaidFeature>
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/email-notifications"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewSsoConfig">
                  <EmailNotificationsPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/inbound-email-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewSsoConfig">
                  <PaidFeature
                    feature="inbound_email"
                    title="Email Inbox Monitoring"
                    description="Watches a mailbox so replies to notification emails land back on the thread they came from."
                  >
                    <InboundEmailConfigPage />
                  </PaidFeature>
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/app-store"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewExtensions">
                  <AppStore />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/ai-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAiConfig">
                  <AiConfigPage />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/content-templates"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canManageContentTemplates">
                  <ContentTemplates />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/logs"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canViewAuditLogs">
                  <Logs />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route
          path="/application-id-config"
          element={
            isAuthenticated ? (
              <DashboardLayout>
                <ProtectedRoute requiredPermission="canManageApplicationIdConfig">
                  <ApplicationIdConfig />
                </ProtectedRoute>
              </DashboardLayout>
            ) : (
              <Navigate to="/login" replace />
            )
          }
        />

        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </Router>
    </>
  );

  return (
    <BrandingProvider>
    <EditionProvider>
      <TerminologyProvider>
    <PageTitleProvider>
    {/*
      WorkflowsProvider fetches from an authenticated-only endpoint, unlike its three
      siblings above (branding/edition/terminology are meant to render on the sign-in
      page too). Gating it here — rather than mounting it unconditionally like they do —
      keeps that fetch from firing for a signed-out visitor, while still mounting it once
      per session rather than once per route (which nesting it inside DashboardLayout,
      remounted on every navigation, would cause).
    */}
    {isAuthenticated ? <WorkflowsProvider>{content}</WorkflowsProvider> : content}
    </PageTitleProvider>
      </TerminologyProvider>
    </EditionProvider>
    </BrandingProvider>
  );
}

export default App;
