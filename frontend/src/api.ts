import axios from 'axios';

import type { MentionableUser, AssessorAvailability, RetestCompletionLog, RetestActivitySummary, LoginRequest, LoginResponse, User, Role, ResourcePermissions, ApiResponse, PagedApiResponse, CreateUserRequest, UpdateUserRequest, Team, CreateTeamRequest, UpdateTeamRequest, CreateRoleRequest, UpdateRoleRequest, ApiKey, CreateApiKeyRequest, CreateApiKeyResponse, AssessmentType, CreateAssessmentTypeRequest, UpdateAssessmentTypeRequest, Organization, CreateOrganizationRequest, UpdateOrganizationRequest, Application, ApplicationStatus, ApplicationComment, ApplicationImportResult, ApplicationImportPlan, CreateApplicationRequest, UpdateApplicationRequest, ApplicationConnection, CreateApplicationConnectionRequest, UpdateApplicationConnectionRequest, ReportTemplate, ReportTemplateSummary, CreateReportTemplateRequest, UpdateReportTemplateRequest, Assessment, CreateAssessmentRequest, UpdateAssessmentRequest, AssessmentMetrics, VulnerabilityCategory, CreateVulnerabilityCategoryRequest, UpdateVulnerabilityCategoryRequest, DefaultVulnerability, CreateDefaultVulnerabilityRequest, UpdateDefaultVulnerabilityRequest, DefaultVulnerabilityImportResult, UserDefinedField, Vulnerability, VulnerabilityListItem, VulnerabilityComment, CreateVulnerabilityRequest, UpdateVulnerabilityRequest, UpdateRemediationPlanRequest, UpdateVulnerabilityExceptionRequest, AssessmentFile, EntityFieldConfig, FieldScope, PeerReview, UpdatePeerReviewRequest, AcceptPeerReviewRequest, AssessmentWorkflowConfig, ChecklistTemplate, CreateChecklistTemplateRequest, UpdateChecklistTemplateRequest, AssessmentChecklist, AddAssessmentChecklistRequest, UpdateAssessmentChecklistRequest, AssignedUser, AssignUserRequest, UserApplicationAssignment, SsoConfig, SsoStatus, AzureDirectoryUser, NotebookNode, NotebookSearchResult, CreateNotebookNodeRequest, UpdateNotebookNodeRequest, MoveNotebookNodeRequest, NotebookAttachment, Retest, CreateRetestRequest, UpdateRetestRequest, CompleteRetestRequest, RetestReportReady, EmailConfig, UpdateEmailConfigRequest, TestEmailRequest, TestEmailResponse, InboundEmailConfig, UpdateInboundEmailConfigRequest, Branding, BrandingAssetSlot, UpdateBrandingSizesRequest, EmailNotificationConfig, UpdateEmailNotificationConfigRequest, NotificationPreference, UpdateNotificationPreferencesRequest, AiProviderConfig, DelegatedAiKind, SaveAiProviderConfigRequest, TestAiProviderRequest, TestAiProviderResponse, AiPromptTemplate, SaveAiPromptTemplateRequest, AiPromptSummary, AiPromptScope, ExecuteAiPromptRequest, AskAiRequest, AiGenerationResponse, SuggestAiTitleRequest, WebSearchConfig, UpdateWebSearchConfigRequest, AiAnonymizationConfig, UpdateAiAnonymizationConfigRequest, AiLogConfig, UpdateAiLogConfigRequest, AiRequestLog, AiTokenUsageDay, UserAccessLog, UserActivityLog, LogRetention, McpServerConfig, McpStatus, McpToolCallLog, Notification, NotificationTargetType, SurveyTemplate, CreateSurveyTemplateRequest, UpdateSurveyTemplateRequest, ApplicationSurvey, AssessmentSurveyRequest, AddAssessmentSurveyRequest, UpdateApplicationSurveyRequest, ApplicationIdConfig, VulnerabilityIdConfig, ReportDocuments, Campaign, CreateCampaignRequest, UpdateCampaignRequest, AssessmentImportPreview, AssessmentImportResult, ManagerDashboardSummary, OrganizationDashboard, OrganizationDashboardFilters, OrganizationDashboardConfig, ManagerDashboardStats, ManagerDashboardAssessment, ManagerDashboardVulnerability, ManagerDashboardVulnerabilityDetail, ManagerDashboardFilters, VulnerabilityTrendSummary, RemediationQueueRow, RemediationQueueSummary, AssignableUser, SubOrganization, SubOrganizationRequest, VulnerabilityStageCompletion, Extension, ExtensionLog, UpdateExtensionRequest, ExternalApplication, EditionStatus, UpgradeRequired, ContentTemplate, ContentTemplateScope, UserFieldValues, GlobalSearchResult, SaveContentTemplateRequest,
  PasswordPolicy,
  TerminologyConfig,
  Workflow,
  WorkflowUsage,
  CreateWorkflowRequest,
  UpdateWorkflowRequest,
  WorkflowMovePreview,
  HolidayRegion,
  TimeOffEntry,
  UserAvailability,
  ScheduleBlock,
  ScheduleBlockRequest,
  RegionHolidays,
  Unavailability,
  HolidayEntry,
  AssumedRole,
  AssumeRoleRequest,
  AssumeRoleResponse,
  AssumeRoleOptions,
  RoleAssumptionLog,
} from './types';
import { clearAssumption, originalToken } from './utils/assumeRole';

const READ_ONLY_MESSAGE = 'Read-only while viewing as a client role.';

const api = axios.create({
  baseURL: '/api/v1',
  headers: {
    'Content-Type': 'application/json',
  },
});

function isJwtExpired(token: string): boolean {
  try {
    const payload = JSON.parse(atob(token.split('.')[1]));
    return typeof payload.exp === 'number' && payload.exp * 1000 < Date.now();
  } catch {
    return true;
  }
}

// Add a request interceptor to add auth token
api.interceptors.request.use((config) => {
  // A caller that set Authorization itself (assumeRoleApi: always the original token) wins.
  if (config.headers.Authorization) return config;
  // A login never carries a bearer token: a stale (e.g. assumed) one must not ride along.
  if (config.url?.includes('/auth/login')) return config;
  const token = localStorage.getItem('token');
  if (token) {
    if (isJwtExpired(token)) {
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      clearAssumption();
      window.dispatchEvent(new Event('logout'));
      window.location.href = '/login';
      return Promise.reject(new Error('Session expired'));
    }
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

// Add a response interceptor to handle auth errors
api.interceptors.response.use(
  (response) => response,
  (error) => {
    // Don't redirect on login endpoint failures - let the login page handle them
    const isLoginEndpoint = error.config?.url?.includes('/auth/login');

    if (error.response?.status === 401 && !isLoginEndpoint) {
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      clearAssumption();

      // Dispatch custom event to notify App component
      window.dispatchEvent(new Event('logout'));

      window.location.href = '/login';
    }

    // 402 means this build does not include what was asked for — not that the caller
    // did something wrong. Announce it so one dialog can explain it everywhere, which
    // also means a gate the UI forgot to render still fails as an upgrade prompt
    // rather than as a raw error toast.
    if (error.response?.status === 402) {
      window.dispatchEvent(new CustomEvent<UpgradeRequired>('upgrade-required', {
        detail: error.response.data as UpgradeRequired,
      }));
    }

    // A client-role view is read-only: the server refuses every write with this message.
    // Toasts are raised from React, so announce it and let App show it.
    if (error.response?.status === 403
        && error.response.data?.message === READ_ONLY_MESSAGE) {
      window.dispatchEvent(new CustomEvent<string>('assume-role:read-only', {
        detail: READ_ONLY_MESSAGE,
      }));
    }
    return Promise.reject(error);
  }
);

/**
 * Origin-relative URLs for files streamed by the backend.
 *
 * These go into `<a href>` and `<img src>`, so they are absolute paths rather
 * than axios-relative ones. Object storage is never addressed directly from the
 * browser: the backend authorizes and streams every read, and the browser
 * authenticates with the media cookie issued at login (an `<a>` or `<img>`
 * cannot set an Authorization header).
 */
export const fileUrls = {
  assessmentFile: (assessmentId: string, fileId: string) =>
    `/api/v1/assessments/${assessmentId}/files/${fileId}/content`,
  exceptionFile: (assessmentId: string, vulnId: string, fileId: string) =>
    `/api/v1/assessments/${assessmentId}/vulnerabilities/${vulnId}/exception-files/${fileId}/content`,
  notebookFile: (nodeId: string, fileId: string) =>
    `/api/v1/notebook/nodes/${nodeId}/files/${fileId}/content`,
  report: (assessmentId: string, type: string = 'DOCX') =>
    `/api/v1/reports/${assessmentId}/documents/${encodeURIComponent(type)}/content`,
};

/**
 * Stream a file body to an upload target returned by a `prepare` call.
 *
 * `baseURL: ''` because the backend hands back a full origin-relative path; the
 * request still goes through the axios instance so it picks up the auth header.
 */
export async function uploadFileContent(uploadUrl: string, file: File): Promise<void> {
  await api.put(uploadUrl, file, {
    baseURL: '',
    params: { fileName: file.name },
    headers: { 'Content-Type': file.type || 'application/octet-stream' },
  });
}

export const authApi = {
  login: async (credentials: LoginRequest): Promise<LoginResponse> => {
    const response = await api.post<LoginResponse>('/auth/login', credentials);
    return response.data;
  },
  // Note: /auth/me returns a flat object, not the usual { data: ... } envelope
  getMe: () =>
    api.get<{ id: string; username: string; authorities: string[]; roles?: string[]; isInternal?: boolean; assumed?: AssumedRole }>('/auth/me').then(r => r.data),
  /**
   * Clears the server-set media cookie. The JWT is stateless, so callers must
   * still drop their own copy of the token; this only revokes the browser's
   * ability to fetch images and file downloads.
   */
  // The caller clears the stored token right after calling this, before the request
  // interceptor runs, so the token is passed in: without it the server sees nobody and
  // records no sign-out.
  logout: (token?: string | null) =>
    api
      .post<{ message: string }>(
        '/auth/logout',
        undefined,
        token ? { headers: { Authorization: `Bearer ${token}` } } : undefined,
      )
      .then(r => r.data),
  forgotPassword: (email: string) =>
    api.post<{ message: string }>('/auth/forgot-password', { email }).then(r => r.data),
  resetPassword: (token: string, newPassword: string) =>
    api.post<{ message: string }>('/auth/reset-password', { token, newPassword }).then(r => r.data),
};

export const profileApi = {
  me: async (): Promise<ApiResponse<User>> => {
    const response = await api.get<ApiResponse<User>>('/users/me');
    return response.data;
  },
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post('/users/me/change-password', { currentPassword, newPassword }),
  uploadImage: async (file: File): Promise<ApiResponse<{ profileImageId: string }>> => {
    const form = new FormData();
    form.append('file', file);
    const response = await api.post<ApiResponse<{ profileImageId: string }>>(
      '/users/me/profile-image', form,
      { headers: { 'Content-Type': 'multipart/form-data' } },
    );
    return response.data;
  },
  removeImage: () => api.delete('/users/me/profile-image'),
  avatarMap: async (): Promise<ApiResponse<Record<string, { seed: string; profileImageId?: string | null }>>> => {
    const response = await api.get<ApiResponse<Record<string, { seed: string; profileImageId?: string | null }>>>('/users/avatars');
    return response.data;
  },
};

/**
 * The filename a download endpoint chose, off its Content-Disposition. Handles the RFC 5987
 * `filename*=UTF-8''…` form first — that is the one servers send when the name is not pure
 * ASCII, and it wins over the plain `filename=` fallback that sits beside it.
 */
export function filenameFromContentDisposition(header?: string): string | null {
  if (!header) return null;
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1].trim());
    } catch {
      // A malformed value should fall through to the plain form, not blow up the download.
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(header);
  return plain ? plain[1].trim() : null;
}

export const usersApi = {
  getAll: async (
    page = 0,
    size = 10,
    search = '',
    sort = '',
    /** Optional narrowing filters; an empty value is left off the request entirely. */
    filters: {
      roleId?: string;
      teamId?: string;
      organizationId?: string;
      type?: 'INTERNAL' | 'EXTERNAL' | '';
    } = {},
  ): Promise<PagedApiResponse<User[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
    });
    if (search) {
      params.append('search', search);
    }
    if (sort) {
      params.append('sort', sort);
    }
    Object.entries(filters).forEach(([key, value]) => {
      if (value) params.append(key, value);
    });
    const response = await api.get<PagedApiResponse<User[]>>(`/users?${params.toString()}`);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<User>> => {
    const response = await api.get<ApiResponse<User>>(`/users/${id}`);
    return response.data;
  },

  /**
   * Emails a reset link to a user, as an administrator. Unlike the public forgot-password
   * endpoint — which must answer identically whatever happens so it cannot be used to discover
   * which addresses have accounts — this one reports why it could not send.
   */
  sendPasswordReset: async (id: string): Promise<ApiResponse<{ email: string }>> =>
    (await api.post<ApiResponse<{ email: string }>>(`/users/${id}/password-reset`)).data,

  create: async (user: CreateUserRequest): Promise<ApiResponse<User>> => {
    const response = await api.post<ApiResponse<User>>('/users', user);
    return response.data;
  },

  update: async (id: string, user: UpdateUserRequest): Promise<ApiResponse<User>> => {
    const response = await api.put<ApiResponse<User>>(`/users/${id}`, user);
    return response.data;
  },

  getApplicationAssignments: async (id: string): Promise<ApiResponse<UserApplicationAssignment[]>> => {
    const response = await api.get<ApiResponse<UserApplicationAssignment[]>>(`/users/${id}/application-assignments`);
    return response.data;
  },

  syncApplicationAssignments: async (
    id: string,
    assignments: { applicationId: string; accessLevel: 'READ' | 'WRITE' }[],
  ): Promise<ApiResponse<UserApplicationAssignment[]>> => {
    const response = await api.put<ApiResponse<UserApplicationAssignment[]>>(
      `/users/${id}/application-assignments`, { assignments });
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/users/${id}`);
    return response.data;
  },
};

export const rolesApi = {
  getAll: async (page = 0, size = 10, search = '', sort = ''): Promise<PagedApiResponse<Role[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
    });
    if (search) {
      params.append('search', search);
    }
    if (sort) {
      params.append('sort', sort);
    }
    const response = await api.get<PagedApiResponse<Role[]>>(`/roles?${params.toString()}`);
    return response.data;
  },

  getAllUnpaginated: async (): Promise<ApiResponse<Role[]>> => {
    const response = await api.get<ApiResponse<Role[]>>('/roles?size=1000');
    return response.data;
  },

  create: async (role: CreateRoleRequest): Promise<ApiResponse<Role>> => {
    const response = await api.post<ApiResponse<Role>>('/roles', role);
    return response.data;
  },

  update: async (id: string, role: UpdateRoleRequest): Promise<ApiResponse<Role>> => {
    const response = await api.put<ApiResponse<Role>>(`/roles/${id}`, role);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/roles/${id}`);
    return response.data;
  },
};

export const permissionsApi = {
  getAll: async (): Promise<ApiResponse<ResourcePermissions[]>> => {
    const response = await api.get<ApiResponse<ResourcePermissions[]>>('/permissions');
    return response.data;
  },
};

export const apiKeysApi = {
  // Self-service user keys — always scoped to the authenticated caller's own keys.
  listMine: async (): Promise<ApiResponse<ApiKey[]>> => {
    const response = await api.get<ApiResponse<ApiKey[]>>('/api-keys');
    return response.data;
  },

  createMine: async (request: CreateApiKeyRequest): Promise<ApiResponse<CreateApiKeyResponse>> => {
    const response = await api.post<ApiResponse<CreateApiKeyResponse>>('/api-keys', request);
    return response.data;
  },

  revokeMine: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/api-keys/${id}`);
    return response.data;
  },
};

export const teamsApi = {
  getAll: async (page = 0, size = 10, search = '', sort = ''): Promise<PagedApiResponse<Team[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
    });
    if (search) {
      params.append('search', search);
    }
    if (sort) {
      params.append('sort', sort);
    }
    const response = await api.get<PagedApiResponse<Team[]>>(`/teams?${params.toString()}`);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Team>> => {
    const response = await api.get<ApiResponse<Team>>(`/teams/${id}`);
    return response.data;
  },

  create: async (team: CreateTeamRequest): Promise<ApiResponse<Team>> => {
    const response = await api.post<ApiResponse<Team>>('/teams', team);
    return response.data;
  },

  update: async (id: string, team: UpdateTeamRequest): Promise<ApiResponse<Team>> => {
    const response = await api.put<ApiResponse<Team>>(`/teams/${id}`, team);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/teams/${id}`);
    return response.data;
  },

  getUsersInTeam: async (teamId: string): Promise<ApiResponse<User[]>> => {
    const response = await api.get<ApiResponse<User[]>>(`/teams/${teamId}/users`);
    return response.data;
  },

  addUserToTeam: async (teamId: string, userId: string): Promise<ApiResponse<void>> => {
    const response = await api.post<ApiResponse<void>>(`/teams/${teamId}/users/${userId}`);
    return response.data;
  },

  removeUserFromTeam: async (teamId: string, userId: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/teams/${teamId}/users/${userId}`);
    return response.data;
  },
};

export const assessmentAssignmentApi = {
  /**
   * Users who can be added as assessors on an assessment — the assessment team's members, or all
   * internal users when it has no team. Gated on assessment access rather than users:read, so it
   * works for assessors who can't browse the user directory.
   */
  getAssignableAssessors: async (assessmentId: string): Promise<ApiResponse<AssignableUser[]>> => {
    const response = await api.get<ApiResponse<AssignableUser[]>>(
      `/assessments/${assessmentId}/assignable-assessors`);
    return response.data;
  },
};

/**
 * "View as another role". Every call carries the ORIGINAL (super admin) token explicitly:
 * these endpoints, and the organization lists the pickers use, refuse an assumed token, and
 * the assumed role usually cannot list roles or organizations anyway. A 401 here means the
 * original token has expired, which the response interceptor handles by ending the session.
 */
const originalAuth = () => ({ headers: { Authorization: `Bearer ${originalToken() ?? ''}` } });

export const assumeRoleApi = {
  options: () =>
    api.get<AssumeRoleOptions>('/auth/assume-role/options', originalAuth()).then(r => r.data),
  assume: (body: AssumeRoleRequest) =>
    api.post<AssumeRoleResponse>('/auth/assume-role', body, originalAuth()).then(r => r.data),
  resume: () =>
    api.post<{ message: string }>('/auth/assume-role/resume', undefined, originalAuth()).then(r => r.data),
  organizations: (query = '') => {
    const params = new URLSearchParams({ page: '0', size: '20' });
    if (query) params.append('search', query);
    return api.get<PagedApiResponse<Organization[]>>(`/organizations?${params.toString()}`, originalAuth())
      .then(r => r.data);
  },
  subOrganizations: (orgId: string) =>
    api.get<ApiResponse<SubOrganization[]>>(`/organizations/${orgId}/sub-organizations`, originalAuth())
      .then(r => r.data),
};

export const subOrganizationsApi = {
  /**
   * Every division the caller can see, across organizations, each carrying its owning
   * organization's id and name. For pickers that have no single organization in hand.
   */
  listAll: async (name?: string): Promise<ApiResponse<SubOrganization[]>> => {
    const response = await api.get<ApiResponse<SubOrganization[]>>('/sub-organizations',
      name ? { params: { name } } : undefined);
    return response.data;
  },

  /** Divisions within an organization, each with the number of applications attributed to it. */
  list: async (organizationId: string): Promise<ApiResponse<SubOrganization[]>> => {
    const response = await api.get<ApiResponse<SubOrganization[]>>(
      `/organizations/${organizationId}/sub-organizations`);
    return response.data;
  },

  create: async (organizationId: string, data: SubOrganizationRequest): Promise<ApiResponse<SubOrganization>> => {
    const response = await api.post<ApiResponse<SubOrganization>>(
      `/organizations/${organizationId}/sub-organizations`, data);
    return response.data;
  },

  update: async (organizationId: string, id: string, data: SubOrganizationRequest): Promise<ApiResponse<SubOrganization>> => {
    const response = await api.put<ApiResponse<SubOrganization>>(
      `/organizations/${organizationId}/sub-organizations/${id}`, data);
    return response.data;
  },

  /** Rejected with 409 while applications are still attributed to it. */
  delete: async (organizationId: string, id: string): Promise<ApiResponse<{ id: string; status: string }>> => {
    const response = await api.delete<ApiResponse<{ id: string; status: string }>>(
      `/organizations/${organizationId}/sub-organizations/${id}`);
    return response.data;
  },
};

export const campaignsApi = {
  getAll: async (page = 0, size = 10, search = '', sort = ''): Promise<PagedApiResponse<Campaign[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
    });
    if (search) {
      params.append('search', search);
    }
    if (sort) {
      params.append('sort', sort);
    }
    const response = await api.get<PagedApiResponse<Campaign[]>>(`/campaigns?${params.toString()}`);
    return response.data;
  },

  getAllUnpaged: async (): Promise<ApiResponse<Campaign[]>> => {
    const response = await api.get<ApiResponse<Campaign[]>>('/campaigns/all');
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Campaign>> => {
    const response = await api.get<ApiResponse<Campaign>>(`/campaigns/${id}`);
    return response.data;
  },

  create: async (campaign: CreateCampaignRequest): Promise<ApiResponse<Campaign>> => {
    const response = await api.post<ApiResponse<Campaign>>('/campaigns', campaign);
    return response.data;
  },

  update: async (id: string, campaign: UpdateCampaignRequest): Promise<ApiResponse<Campaign>> => {
    const response = await api.put<ApiResponse<Campaign>>(`/campaigns/${id}`, campaign);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/campaigns/${id}`);
    return response.data;
  },
};

// Shared query-param builder for every manager dashboard endpoint
function managerDashboardParams(filters: ManagerDashboardFilters): URLSearchParams {
  const params = new URLSearchParams();
  if (filters.search) params.append('search', filters.search);
  if (filters.applicationId) params.append('applicationId', filters.applicationId);
  if (filters.assessmentTypeId) params.append('assessmentTypeId', filters.assessmentTypeId);
  if (filters.assessorId) params.append('assessorId', filters.assessorId);
  if (filters.status) params.append('status', filters.status);
  if (filters.teamId) params.append('teamId', filters.teamId);
  if (filters.campaignId) params.append('campaignId', filters.campaignId);
  if (filters.severities) filters.severities.forEach((s) => params.append('severities', s));
  if (filters.startDateFrom) params.append('startDateFrom', filters.startDateFrom);
  if (filters.startDateTo) params.append('startDateTo', filters.startDateTo);
  if (filters.endDateFrom) params.append('endDateFrom', filters.endDateFrom);
  if (filters.endDateTo) params.append('endDateTo', filters.endDateTo);
  if (filters.showCompleted !== undefined) params.append('showCompleted', String(filters.showCompleted));
  return params;
}

export const organizationDashboardApi = {
  /** Tracked-finding counts for the Organizational Dashboard, narrowed by the page's filters. */
  getSummary: async (filters: OrganizationDashboardFilters = {}): Promise<ApiResponse<OrganizationDashboard>> => {
    const params: Record<string, string> = {};
    if (filters.organizationIds?.length) params.organizationIds = filters.organizationIds.join(',');
    if (filters.subOrganizationId) params.subOrganizationId = filters.subOrganizationId;
    if (filters.assessmentTypeIds?.length) params.assessmentTypeIds = filters.assessmentTypeIds.join(',');
    if (filters.applicationIds?.length) params.applicationIds = filters.applicationIds.join(',');
    if (filters.openedFrom) params.openedFrom = filters.openedFrom;
    if (filters.openedTo) params.openedTo = filters.openedTo;
    const response = await api.get<ApiResponse<OrganizationDashboard>>(
      '/organization-dashboard/summary', { params });
    return response.data;
  },

  /**
   * Ids of the assessment types with findings in the given organizations / sub-organization (within the
   * caller's scope). Only those two filters apply; the others are never sent.
   */
  getAssessmentTypeIds: async (
    filters: Pick<OrganizationDashboardFilters, 'organizationIds' | 'subOrganizationId'> = {},
  ): Promise<ApiResponse<string[]>> => {
    const params: Record<string, string> = {};
    if (filters.organizationIds?.length) params.organizationIds = filters.organizationIds.join(',');
    if (filters.subOrganizationId) params.subOrganizationId = filters.subOrganizationId;
    const response = await api.get<ApiResponse<string[]>>('/organization-dashboard/assessment-types', { params });
    return response.data;
  },

  getConfig: async (): Promise<ApiResponse<OrganizationDashboardConfig>> => {
    const response = await api.get<ApiResponse<OrganizationDashboardConfig>>('/organization-dashboard/config');
    return response.data;
  },

  /** Super Admin only. Changing the SLA-tracking switch makes the server recalculate due dates. */
  updateConfig: async (config: OrganizationDashboardConfig): Promise<ApiResponse<OrganizationDashboardConfig>> => {
    const response = await api.put<ApiResponse<OrganizationDashboardConfig>>('/organization-dashboard/config', config);
    return response.data;
  },
};

export const managerDashboardApi = {
  getSummary: async (): Promise<ApiResponse<ManagerDashboardSummary>> => {
    const response = await api.get<ApiResponse<ManagerDashboardSummary>>('/manager-dashboard/summary');
    return response.data;
  },

  getStats: async (filters: ManagerDashboardFilters): Promise<ApiResponse<ManagerDashboardStats>> => {
    const response = await api.get<ApiResponse<ManagerDashboardStats>>(
      `/manager-dashboard/stats?${managerDashboardParams(filters).toString()}`);
    return response.data;
  },

  searchAssessments: async (
    filters: ManagerDashboardFilters, page = 0, size = 25, sort?: string
  ): Promise<PagedApiResponse<ManagerDashboardAssessment[]>> => {
    const params = managerDashboardParams(filters);
    params.append('page', page.toString());
    params.append('size', size.toString());
    // No sort means the endpoint's own default, newest first. Defaulting to a start-date sort
    // here sank every assessment without a start date — most of them — below the few that have
    // one, so work finished yesterday sat pages behind assessments years old.
    if (sort) params.append('sort', sort);
    const response = await api.get<PagedApiResponse<ManagerDashboardAssessment[]>>(
      `/manager-dashboard/assessments?${params.toString()}`);
    return response.data;
  },

  searchVulnerabilities: async (
    filters: ManagerDashboardFilters, page = 0, size = 25, sort?: string
  ): Promise<PagedApiResponse<ManagerDashboardVulnerability[]>> => {
    const params = managerDashboardParams(filters);
    params.append('page', page.toString());
    params.append('size', size.toString());
    if (sort) params.append('sort', sort);
    const response = await api.get<PagedApiResponse<ManagerDashboardVulnerability[]>>(
      `/manager-dashboard/vulnerabilities?${params.toString()}`);
    return response.data;
  },

  getVulnerabilityDetail: async (id: string): Promise<ApiResponse<ManagerDashboardVulnerabilityDetail>> => {
    const response = await api.get<ApiResponse<ManagerDashboardVulnerabilityDetail>>(
      `/manager-dashboard/vulnerabilities/${id}`);
    return response.data;
  },

  exportAssessmentsCsv: async (filters: ManagerDashboardFilters): Promise<Blob> => {
    const response = await api.get('/manager-dashboard/export/assessments.csv', {
      params: managerDashboardParams(filters),
      responseType: 'blob',
    });
    return response.data;
  },

  exportVulnerabilitiesCsv: async (filters: ManagerDashboardFilters): Promise<Blob> => {
    const response = await api.get('/manager-dashboard/export/vulnerabilities.csv', {
      params: managerDashboardParams(filters),
      responseType: 'blob',
    });
    return response.data;
  },
};

export const assessmentTypesApi = {
  getAll: async (page = 0, size = 10, sort = 'name,asc', search = ''): Promise<PagedApiResponse<AssessmentType[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
      sort: sort,
    });
    if (search) {
      params.append('search', search);
    }
    const response = await api.get<PagedApiResponse<AssessmentType[]>>(`/assessment-types?${params.toString()}`);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<AssessmentType>> => {
    const response = await api.get<ApiResponse<AssessmentType>>(`/assessment-types/${id}`);
    return response.data;
  },

  create: async (assessmentType: CreateAssessmentTypeRequest): Promise<ApiResponse<AssessmentType>> => {
    const response = await api.post<ApiResponse<AssessmentType>>('/assessment-types', assessmentType);
    return response.data;
  },

  update: async (id: string, assessmentType: UpdateAssessmentTypeRequest): Promise<ApiResponse<AssessmentType>> => {
    const response = await api.put<ApiResponse<AssessmentType>>(`/assessment-types/${id}`, assessmentType);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/assessment-types/${id}`);
    return response.data;
  },
};

export const organizationsApi = {
  getAll: async (page = 0, size = 10, search = '', sort = ''): Promise<PagedApiResponse<Organization[]>> => {
    const params = new URLSearchParams({
      page: page.toString(),
      size: size.toString(),
    });
    if (search) {
      params.append('search', search);
    }
    if (sort) {
      params.append('sort', sort);
    }
    const response = await api.get<PagedApiResponse<Organization[]>>(`/organizations?${params.toString()}`);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Organization>> => {
    const response = await api.get<ApiResponse<Organization>>(`/organizations/${id}`);
    return response.data;
  },

  create: async (organization: CreateOrganizationRequest): Promise<ApiResponse<Organization>> => {
    const response = await api.post<ApiResponse<Organization>>('/organizations', organization);
    return response.data;
  },

  update: async (id: string, organization: UpdateOrganizationRequest): Promise<ApiResponse<Organization>> => {
    const response = await api.put<ApiResponse<Organization>>(`/organizations/${id}`, organization);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/organizations/${id}`);
    return response.data;
  },

  getAssignedUsers: async (orgId: string): Promise<ApiResponse<AssignedUser[]>> => {
    const response = await api.get<ApiResponse<AssignedUser[]>>(`/organizations/${orgId}/users`);
    return response.data;
  },

  assignUser: async (orgId: string, data: AssignUserRequest): Promise<ApiResponse<AssignedUser>> => {
    const response = await api.post<ApiResponse<AssignedUser>>(`/organizations/${orgId}/users`, data);
    return response.data;
  },

  updateAssignedUser: async (orgId: string, userId: string, data: { accessLevel: string }): Promise<ApiResponse<AssignedUser>> => {
    const response = await api.put<ApiResponse<AssignedUser>>(`/organizations/${orgId}/users/${userId}`, data);
    return response.data;
  },

  removeAssignedUser: async (orgId: string, userId: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/organizations/${orgId}/users/${userId}`);
    return response.data;
  },
};

export const applicationsApi = {
  getAll: async (
    page = 0,
    size = 10,
    search = '',
    sort = '',
    /** Optional narrowing filters; an empty value is left off the request entirely. */
    filters: {
      organizationId?: string;
      subOrganizationId?: string;
      status?: ApplicationStatus | '';
      /** Multi-select forms, each matched as "any of"; sent comma-joined so Spring binds a list. */
      organizationIds?: string[];
      subOrganizationIds?: string[];
      statuses?: ApplicationStatus[];
      /** Only applications whose survey answers contain this text. */
      surveyText?: string;
    } = {},
  ): Promise<PagedApiResponse<Application[]>> => {
    const params: Record<string, string | number> = { page, size };
    if (search) {
      params.search = search;
    }
    if (sort) {
      params.sort = sort;
    }
    Object.entries(filters).forEach(([key, value]) => {
      if (Array.isArray(value)) {
        if (value.length) params[key] = value.join(',');
      } else if (value) {
        params[key] = value;
      }
    });
    const response = await api.get<PagedApiResponse<Application[]>>('/applications', { params });
    return response.data;
  },

  /** Admin only: upsert applications from a CSV (matched by appId, then name). */
  importCsv: async (file: File, fingerprint?: string, acknowledgeRetired?: boolean): Promise<ApiResponse<ApplicationImportResult>> => {
    const form = new FormData();
    form.append('file', file);
    if (fingerprint) form.append('fingerprint', fingerprint);
    if (acknowledgeRetired) form.append('acknowledgeRetired', 'true');
    const response = await api.post<ApiResponse<ApplicationImportResult>>(
      '/applications/import', form, { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  /** Dry run of the sync: what it would create, update and decommission, plus a fingerprint to confirm against. */
  importPreview: async (file: File, acknowledgeRetired?: boolean): Promise<ApiResponse<ApplicationImportPlan>> => {
    const form = new FormData();
    form.append('file', file);
    if (acknowledgeRetired) form.append('acknowledgeRetired', 'true');
    const response = await api.post<ApiResponse<ApplicationImportPlan>>(
      '/applications/import/preview', form, { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  /** Admin only: other systems' exports the sync accepts as uploaded, detected by header. */
  importFormats: async (): Promise<ApiResponse<string[]>> => {
    const response = await api.get<ApiResponse<string[]>>('/applications/import/formats');
    return response.data;
  },

  /** Admin only: the CSV layout the sync accepts, with an example row. */
  importTemplate: async (): Promise<Blob> => {
    const response = await api.get('/applications/import/template', { responseType: 'blob' });
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Application>> => {
    const response = await api.get<ApiResponse<Application>>(`/applications/${id}`);
    return response.data;
  },

  create: async (application: CreateApplicationRequest): Promise<ApiResponse<Application>> => {
    const response = await api.post<ApiResponse<Application>>('/applications', application);
    return response.data;
  },

  update: async (id: string, application: UpdateApplicationRequest): Promise<ApiResponse<Application>> => {
    const response = await api.put<ApiResponse<Application>>(`/applications/${id}`, application);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/applications/${id}`);
    return response.data;
  },

  getAssignedUsers: async (appId: string): Promise<ApiResponse<AssignedUser[]>> => {
    const response = await api.get<ApiResponse<AssignedUser[]>>(`/applications/${appId}/users`);
    return response.data;
  },

  assignUser: async (appId: string, data: AssignUserRequest): Promise<ApiResponse<AssignedUser>> => {
    const response = await api.post<ApiResponse<AssignedUser>>(`/applications/${appId}/users`, data);
    return response.data;
  },

  updateAssignedUser: async (appId: string, userId: string, data: { accessLevel: string }): Promise<ApiResponse<AssignedUser>> => {
    const response = await api.put<ApiResponse<AssignedUser>>(`/applications/${appId}/users/${userId}`, data);
    return response.data;
  },

  removeAssignedUser: async (appId: string, userId: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/applications/${appId}/users/${userId}`);
    return response.data;
  },

  getSubscribers: async (appId: string): Promise<ApiResponse<string[]>> => {
    const response = await api.get<ApiResponse<string[]>>(`/applications/${appId}/subscribers`);
    return response.data;
  },

  addSubscriber: async (appId: string, username: string): Promise<ApiResponse<string[]>> => {
    const response = await api.post<ApiResponse<string[]>>(
      `/applications/${appId}/subscribers/${encodeURIComponent(username)}`);
    return response.data;
  },

  removeSubscriber: async (appId: string, username: string): Promise<ApiResponse<string[]>> => {
    const response = await api.delete<ApiResponse<string[]>>(
      `/applications/${appId}/subscribers/${encodeURIComponent(username)}`);
    return response.data;
  },

  addComment: async (appId: string, content: string): Promise<ApiResponse<ApplicationComment[]>> => {
    const response = await api.post<ApiResponse<ApplicationComment[]>>(`/applications/${appId}/comments`, { content });
    return response.data;
  },

  deleteComment: async (appId: string, commentId: string): Promise<ApiResponse<ApplicationComment[]>> => {
    const response = await api.delete<ApiResponse<ApplicationComment[]>>(`/applications/${appId}/comments/${commentId}`);
    return response.data;
  },
};

export const applicationConnectionsApi = {
  getAll: async (): Promise<ApiResponse<ApplicationConnection[]>> => {
    const response = await api.get<ApiResponse<ApplicationConnection[]>>('/application-connections');
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<ApplicationConnection>> => {
    const response = await api.get<ApiResponse<ApplicationConnection>>(`/application-connections/${id}`);
    return response.data;
  },

  getOutgoing: async (applicationId: string): Promise<ApiResponse<ApplicationConnection[]>> => {
    const response = await api.get<ApiResponse<ApplicationConnection[]>>(`/application-connections/application/${applicationId}/outgoing`);
    return response.data;
  },

  getIncoming: async (applicationId: string): Promise<ApiResponse<ApplicationConnection[]>> => {
    const response = await api.get<ApiResponse<ApplicationConnection[]>>(`/application-connections/application/${applicationId}/incoming`);
    return response.data;
  },

  getAllForApplication: async (applicationId: string): Promise<ApiResponse<ApplicationConnection[]>> => {
    const response = await api.get<ApiResponse<ApplicationConnection[]>>(`/application-connections/application/${applicationId}/all`);
    return response.data;
  },

  create: async (connection: CreateApplicationConnectionRequest): Promise<ApiResponse<ApplicationConnection>> => {
    const response = await api.post<ApiResponse<ApplicationConnection>>('/application-connections', connection);
    return response.data;
  },

  update: async (id: string, connection: UpdateApplicationConnectionRequest): Promise<ApiResponse<ApplicationConnection>> => {
    const response = await api.put<ApiResponse<ApplicationConnection>>(`/application-connections/${id}`, connection);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/application-connections/${id}`);
    return response.data;
  },
};

export const reportTemplatesApi = {
  getAll: async (
    page = 0,
    size = 10,
    name?: string,
    assessmentTypeId?: string,
    active?: boolean,
    sort = 'name,asc'
  ): Promise<PagedApiResponse<ReportTemplateSummary[]>> => {
    const params: Record<string, string | number | boolean> = { page, size, sort };
    if (name) params.name = name;
    if (assessmentTypeId) params.assessmentTypeId = assessmentTypeId;
    if (active !== undefined) params.active = active;

    const response = await api.get<PagedApiResponse<ReportTemplateSummary[]>>('/report-templates', { params });
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<ReportTemplate>> => {
    const response = await api.get<ApiResponse<ReportTemplate>>(`/report-templates/${id}`);
    return response.data;
  },

  getByAssessmentType: async (assessmentTypeId: string): Promise<ApiResponse<ReportTemplateSummary[]>> => {
    const response = await api.get<ApiResponse<ReportTemplateSummary[]>>(
      `/report-templates/by-assessment-type/${assessmentTypeId}`
    );
    return response.data;
  },

  create: async (template: CreateReportTemplateRequest): Promise<ApiResponse<ReportTemplate>> => {
    const response = await api.post<ApiResponse<ReportTemplate>>('/report-templates', template);
    return response.data;
  },

  update: async (id: string, template: UpdateReportTemplateRequest): Promise<ApiResponse<ReportTemplate>> => {
    const response = await api.put<ApiResponse<ReportTemplate>>(`/report-templates/${id}`, template);
    return response.data;
  },

  /** Duplicate a template under a new name — fields, variables, CSS, sections and the DOCX all copied. */
  clone: async (id: string, name: string): Promise<ApiResponse<ReportTemplate>> => {
    const response = await api.post<ApiResponse<ReportTemplate>>(`/report-templates/${id}/clone`, { name });
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<{ status: string; message: string }>> => {
    const response = await api.delete<ApiResponse<{ status: string; message: string }>>(`/report-templates/${id}`);
    return response.data;
  },

  uploadFile: async (id: string, file: File): Promise<ApiResponse<ReportTemplate>> => {
    const formData = new FormData();
    formData.append('file', file);

    const response = await api.post<ApiResponse<ReportTemplate>>(
      `/report-templates/${id}/file`,
      formData,
      {
        headers: {
          'Content-Type': 'multipart/form-data',
        },
      }
    );
    return response.data;
  },

  downloadFile: async (id: string): Promise<Blob> => {
    const response = await api.get(`/report-templates/${id}/file`, {
      responseType: 'blob',
    });
    return response.data;
  },

  uploadRetestFile: async (id: string, file: File): Promise<ApiResponse<ReportTemplate>> => {
    const formData = new FormData();
    formData.append('file', file);

    const response = await api.post<ApiResponse<ReportTemplate>>(
      `/report-templates/${id}/retest-file`,
      formData,
      {
        headers: {
          'Content-Type': 'multipart/form-data',
        },
      }
    );
    return response.data;
  },

  downloadRetestFile: async (id: string): Promise<Blob> => {
    const response = await api.get(`/report-templates/${id}/retest-file`, {
      responseType: 'blob',
    });
    return response.data;
  },

  getVulnerabilityFields: async (): Promise<ApiResponse<UserDefinedField[]>> => {
    const response = await api.get<ApiResponse<UserDefinedField[]>>('/report-templates/vulnerability-fields');
    return response.data;
  },
};

export const assessmentsApi = {
  getAll: async (
    page = 0,
    size = 10,
    applicationId?: string,
    organizationId?: string,
    assessmentTypeId?: string,
    assessorId?: string,
    status?: string,
    name?: string,
    sort = 'createdAt,desc',
    pastDue?: boolean
  ): Promise<PagedApiResponse<Assessment[]>> => {
    const params: Record<string, string | number | boolean> = { page, size, sort };
    if (applicationId) params.applicationId = applicationId;
    if (organizationId) params.organizationId = organizationId;
    if (assessmentTypeId) params.assessmentTypeId = assessmentTypeId;
    if (assessorId) params.assessorId = assessorId;
    if (status) params.status = status;
    if (name) params.name = name;
    if (pastDue) params.pastDue = true;

    const response = await api.get<PagedApiResponse<Assessment[]>>('/assessments', { params });
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Assessment>> => {
    const response = await api.get<ApiResponse<Assessment>>(`/assessments/${id}`);
    return response.data;
  },

  getByApplication: async (applicationId: string, page = 0, size = 10): Promise<PagedApiResponse<Assessment[]>> => {
    const params = { page, size };
    const response = await api.get<PagedApiResponse<Assessment[]>>(
      `/assessments/by-application/${applicationId}`,
      { params }
    );
    return response.data;
  },

  create: async (assessment: CreateAssessmentRequest): Promise<ApiResponse<Assessment>> => {
    const response = await api.post<ApiResponse<Assessment>>('/assessments', assessment);
    return response.data;
  },

  /** The CSV layout the assessment import accepts, with an example row. */
  importTemplate: async (): Promise<Blob> => {
    const response = await api.get('/assessments/import/template', { responseType: 'blob' });
    return response.data;
  },

  /** Dry run of an assessment CSV import — writes nothing. */
  previewImport: async (file: File): Promise<ApiResponse<AssessmentImportPreview>> => {
    const form = new FormData();
    form.append('file', file);
    const response = await api.post<ApiResponse<AssessmentImportPreview>>(
      '/assessments/import/preview', form, { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  /** All-or-nothing import. A 400 whose data is a preview means rows had errors. */
  importCsv: async (file: File, notifyStakeholders: boolean): Promise<ApiResponse<AssessmentImportResult>> => {
    const form = new FormData();
    form.append('file', file);
    form.append('notifyStakeholders', String(notifyStakeholders));
    const response = await api.post<ApiResponse<AssessmentImportResult>>(
      '/assessments/import', form, { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  update: async (id: string, assessment: UpdateAssessmentRequest): Promise<ApiResponse<Assessment>> => {
    const response = await api.put<ApiResponse<Assessment>>(`/assessments/${id}`, assessment);
    return response.data;
  },

  updateStatus: async (id: string, status: string): Promise<ApiResponse<Assessment>> => {
    const response = await api.put<ApiResponse<Assessment>>(`/assessments/${id}`, { status });
    return response.data;
  },

  /**
   * Moves the assessment and its findings to another workflow. With `dryRun` nothing is written and the
   * result previews what would change. Needs config:write.
   */
  moveWorkflow: async (id: string, workflowId: string, dryRun: boolean): Promise<ApiResponse<WorkflowMovePreview>> => {
    const response = await api.post<ApiResponse<WorkflowMovePreview>>(
      `/assessments/${id}/move-workflow`,
      { workflowId, dryRun }
    );
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/assessments/${id}`);
    return response.data;
  },

  validateFieldValues: async (id: string, fieldValues: Record<string, string>): Promise<ApiResponse<Record<string, string>>> => {
    const response = await api.post<ApiResponse<Record<string, string>>>(
      `/assessments/${id}/validate`,
      fieldValues
    );
    return response.data;
  },

  getMetrics: async (organizationId?: string, assessmentTypeIds?: string[]): Promise<ApiResponse<AssessmentMetrics>> => {
    const params: Record<string, string> = {};
    if (organizationId) params.organizationId = organizationId;
    // Comma-joined, as the list endpoint takes a multi-select. Omitted when empty: no types counts every type.
    if (assessmentTypeIds && assessmentTypeIds.length > 0) params.assessmentTypeIds = assessmentTypeIds.join(',');
    const response = await api.get<ApiResponse<AssessmentMetrics>>('/assessments/metrics', { params });
    return response.data;
  },

  getCalendarView: async (
    startDate: string,
    endDate: string,
    page = 0,
    size = 100
  ): Promise<PagedApiResponse<Assessment[]>> => {
    const start = startDate.includes('T') ? startDate : `${startDate}T00:00:00`;
    const end = endDate.includes('T') ? endDate : `${endDate}T23:59:59`;
    const params = { startDate: start, endDate: end, page, size };
    const response = await api.get<PagedApiResponse<Assessment[]>>('/assessments/calendar', { params });
    return response.data;
  },

  /**
   * Which of `assessorIds` are already booked across the window. Unlike checkConflicts,
   * this is asked about every candidate, and answers for the free ones too.
   */
  getAssessorAvailability: async (
    assessmentId: string | null,
    assessorIds: string[],
    startDate: string,
    endDate: string
  ): Promise<ApiResponse<AssessorAvailability[]>> => {
    const response = await api.post<ApiResponse<AssessorAvailability[]>>(
      '/assessments/assessor-availability',
      { assessmentId, assessorIds, startDate, endDate }
    );
    return response.data;
  },

  checkConflicts: async (
    assessmentId: string | null,
    assessorIds: string[],
    startDate: string,
    endDate: string
  ): Promise<ApiResponse<Assessment[]>> => {
    const response = await api.post<ApiResponse<Assessment[]>>('/assessments/check-conflicts', {
      assessmentId,
      assessorIds,
      startDate,
      endDate
    });
    return response.data;
  },

  search: async (filters: {
    page?: number;
    size?: number;
    search?: string; // Combined search across name, application, assessor, status
    startDateFrom?: string;
    startDateTo?: string;
    endDateFrom?: string;
    endDateTo?: string;
    completedDateFrom?: string;
    completedDateTo?: string;
    pastDue?: boolean;
    showCompleted?: boolean;
    onlyCompleted?: boolean;
    assignedToMe?: boolean;
    status?: string;
    /** Multi-select status filter; ORed with each other, ANDed with the rest. */
    statuses?: string[];
    /** Only assessments carrying at least one unfinished survey. */
    openSurveys?: boolean;
    /** Survey review state: waiting (any request unconfirmed) or confirmed (all confirmed). */
    surveyStatus?: 'waiting' | 'confirmed';
    applicationId?: string;
    applicationIds?: string[];
    assessmentTypeId?: string;
    /** Multi-select type filter; ORed with each other, ANDed with the rest. */
    assessmentTypeIds?: string[];
    sort?: string;
  }): Promise<PagedApiResponse<Assessment[]>> => {
    const params: Record<string, string | number | boolean> = {
      page: filters.page ?? 0,
      size: filters.size ?? 10,
      sort: filters.sort ?? 'createdAt,desc'
    };

    // All filters are now supported by the backend
    if (filters.search) params.search = filters.search;
    if (filters.startDateFrom) params.startDateFrom = filters.startDateFrom;
    if (filters.startDateTo) params.startDateTo = filters.startDateTo;
    if (filters.endDateFrom) params.endDateFrom = filters.endDateFrom;
    if (filters.endDateTo) params.endDateTo = filters.endDateTo;
    if (filters.completedDateFrom) params.completedDateFrom = filters.completedDateFrom;
    if (filters.completedDateTo) params.completedDateTo = filters.completedDateTo;
    if (filters.pastDue !== undefined) params.pastDue = filters.pastDue;
    if (filters.showCompleted !== undefined) params.showCompleted = filters.showCompleted;
    if (filters.onlyCompleted !== undefined) params.onlyCompleted = filters.onlyCompleted;
    if (filters.assignedToMe !== undefined) params.assignedToMe = filters.assignedToMe;
    if (filters.status) params.status = filters.status;
    // Comma-joined so Spring binds it to List<String> statuses.
    if (filters.statuses?.length) params.statuses = filters.statuses.join(',');
    if (filters.openSurveys) params.openSurveys = true;
    if (filters.surveyStatus) params.surveyStatus = filters.surveyStatus;
    if (filters.applicationId) params.applicationId = filters.applicationId;
    // Comma-joined so Spring binds it to List<String> applicationIds.
    if (filters.applicationIds?.length) params.applicationIds = filters.applicationIds.join(',');
    if (filters.assessmentTypeId) params.assessmentTypeId = filters.assessmentTypeId;
    // Comma-joined so Spring binds it to List<String> assessmentTypeIds.
    if (filters.assessmentTypeIds?.length) params.assessmentTypeIds = filters.assessmentTypeIds.join(',');

    const response = await api.get<PagedApiResponse<Assessment[]>>('/assessments', { params });
    return response.data;
  },

  acquireLock: async (assessmentId: string, fieldId: string): Promise<void> => {
    await api.post(`/assessments/${assessmentId}/fields/${fieldId}/lock`);
  },

  releaseLock: async (assessmentId: string, fieldId: string): Promise<void> => {
    await api.delete(`/assessments/${assessmentId}/fields/${fieldId}/lock`);
  },

  exportToCsv: async (filters: {
    applicationId?: string;
    organizationId?: string;
    assessmentTypeId?: string;
    assessorId?: string;
    status?: string;
    name?: string;
  }): Promise<Blob> => {
    const params: Record<string, string> = {};
    if (filters.applicationId) params.applicationId = filters.applicationId;
    if (filters.organizationId) params.organizationId = filters.organizationId;
    if (filters.assessmentTypeId) params.assessmentTypeId = filters.assessmentTypeId;
    if (filters.assessorId) params.assessorId = filters.assessorId;
    if (filters.status) params.status = filters.status;
    if (filters.name) params.name = filters.name;

    const response = await api.get('/assessments/export/csv', {
      params,
      responseType: 'blob'
    });
    return response.data;
  },

  // ── File attachment methods ──────────────────────────────────────────────

  prepareUpload: async (
    assessmentId: string,
    fileName: string,
    contentType: string,
    fileSize: number
  ): Promise<ApiResponse<{ fileId: string; uploadUrl: string; storageKey: string }>> => {
    const response = await api.post(
      `/assessments/${assessmentId}/files/prepare`,
      { fileName, contentType, fileSize }
    );
    return response.data;
  },

  confirmUpload: async (
    assessmentId: string,
    fileId: string,
    fileName: string,
    contentType: string,
    fileSize: number
  ): Promise<ApiResponse<import('./types').AssessmentFile>> => {
    const response = await api.post(`/assessments/${assessmentId}/files`, {
      fileId, fileName, contentType, fileSize,
    });
    return response.data;
  },

  /** Origin-relative URL the browser streams the attachment from. */
  getDownloadUrl: (assessmentId: string, fileId: string): string =>
    fileUrls.assessmentFile(assessmentId, fileId),

  deleteFile: async (assessmentId: string, fileId: string): Promise<ApiResponse<void>> => {
    const response = await api.delete(`/assessments/${assessmentId}/files/${fileId}`);
    return response.data;
  },
};

export const vulnerabilityCategoriesApi = {
  getAll: async (): Promise<ApiResponse<VulnerabilityCategory[]>> => {
    const response = await api.get<ApiResponse<VulnerabilityCategory[]>>('/vulnerability-categories');
    return response.data;
  },

  create: async (data: CreateVulnerabilityCategoryRequest): Promise<ApiResponse<VulnerabilityCategory>> => {
    const response = await api.post<ApiResponse<VulnerabilityCategory>>('/vulnerability-categories', data);
    return response.data;
  },

  update: async (id: string, data: UpdateVulnerabilityCategoryRequest): Promise<ApiResponse<VulnerabilityCategory>> => {
    const response = await api.patch<ApiResponse<VulnerabilityCategory>>(`/vulnerability-categories/${id}`, data);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/vulnerability-categories/${id}`);
    return response.data;
  },
};

export const defaultVulnerabilitiesApi = {
  getAll: async (page = 0, size = 25, sort = 'order,asc', archived = false, search = ''): Promise<PagedApiResponse<DefaultVulnerability[]>> => {
    const params = new URLSearchParams({ page: page.toString(), size: size.toString(), sort, archived: archived.toString() });
    if (search.trim()) params.set('search', search.trim());
    const response = await api.get<PagedApiResponse<DefaultVulnerability[]>>(`/default-vulnerabilities?${params}`);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<DefaultVulnerability>> => {
    const response = await api.get<ApiResponse<DefaultVulnerability>>(`/default-vulnerabilities/${id}`);
    return response.data;
  },

  create: async (data: CreateDefaultVulnerabilityRequest): Promise<ApiResponse<DefaultVulnerability>> => {
    const response = await api.post<ApiResponse<DefaultVulnerability>>('/default-vulnerabilities', data);
    return response.data;
  },

  update: async (id: string, data: UpdateDefaultVulnerabilityRequest): Promise<ApiResponse<DefaultVulnerability>> => {
    const response = await api.patch<ApiResponse<DefaultVulnerability>>(`/default-vulnerabilities/${id}`, data);
    return response.data;
  },

  archive: async (id: string): Promise<ApiResponse<DefaultVulnerability>> => {
    const response = await api.patch<ApiResponse<DefaultVulnerability>>(`/default-vulnerabilities/${id}/archive`, {});
    return response.data;
  },

  unarchive: async (id: string): Promise<ApiResponse<DefaultVulnerability>> => {
    const response = await api.patch<ApiResponse<DefaultVulnerability>>(`/default-vulnerabilities/${id}/unarchive`, {});
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/default-vulnerabilities/${id}`);
    return response.data;
  },

  import: async (): Promise<ApiResponse<DefaultVulnerabilityImportResult>> => {
    const response = await api.post<ApiResponse<DefaultVulnerabilityImportResult>>('/default-vulnerabilities/import');
    return response.data;
  },
};

export const vulnerabilitiesApi = {
  getAll: (assessmentId: string, page = 0, size = 100, sort = 'order,asc') =>
    api.get(`/assessments/${assessmentId}/vulnerabilities`, { params: { page, size, sort } })
       .then(r => r.data as PagedApiResponse<Vulnerability[]>),
  /** Persist a manual arrangement. Only the ids given are touched. */
  reorder: (assessmentId: string, order: { id: string; order: number }[]) =>
    api.patch<ApiResponse<Vulnerability[]>>(`/assessments/${assessmentId}/vulnerabilities/reorder`, { order }).then(r => r.data),
  /** Put every finding back in severity order, keeping the current order within each severity. */
  resetOrderBySeverity: (assessmentId: string) =>
    api.post<ApiResponse<Vulnerability[]>>(`/assessments/${assessmentId}/vulnerabilities/reorder/by-severity`).then(r => r.data),

  /** SLA-aware per-severity summary across all vulnerabilities the caller may read (server-scoped).
   *  Takes the same narrowing filters as `searchGlobal` so a summary rendered above the list tracks
   *  it; there is no `includeClosed` — each bucket defines its own open/closed condition. */
  getSummary: (params?: {
    applicationId?: string; applicationIds?: string[]; organizationIds?: string[]; subOrganizationId?: string;
    assessmentId?: string;
    assessmentTypeIds?: string[];
    severities?: string[]; statuses?: string[]; search?: string; openedFrom?: string; openedTo?: string;
    tracked?: boolean; statusGroup?: string; slaState?: string; exceptionState?: string; remediationPlan?: string;
  }) => {
    const { statuses, severities, organizationIds, assessmentTypeIds, applicationIds, tracked, ...rest } = params ?? {};
    const q: Record<string, string> = {};
    for (const [k, v] of Object.entries(rest)) if (v) q[k] = v as string;
    if (tracked !== undefined) q.tracked = String(tracked);
    if (statuses?.length) q.statuses = statuses.join(',');
    if (severities?.length) q.severities = severities.join(',');
    if (organizationIds?.length) q.organizationIds = organizationIds.join(',');
    if (assessmentTypeIds?.length) q.assessmentTypeIds = assessmentTypeIds.join(',');
    if (applicationIds?.length) q.applicationIds = applicationIds.join(',');
    return api.get('/vulnerabilities/summary', { params: q })
              .then(r => r.data as ApiResponse<VulnerabilityTrendSummary>);
  },

  /** Scoped, paginated, filterable global vulnerabilities list (server-side; no per-assessment fan-out). */
  searchGlobal: (params: {
    page?: number; size?: number; sort?: string; search?: string; severities?: string[];
    organizationIds?: string[]; assessmentTypeIds?: string[]; applicationId?: string; applicationIds?: string[]; assessmentId?: string;
    statuses?: string[]; includeClosed?: boolean; openedFrom?: string; openedTo?: string;
    tracked?: boolean; statusGroup?: string; slaState?: string; exceptionState?: string; remediationPlan?: string; subOrganizationId?: string;
  }): Promise<PagedApiResponse<VulnerabilityListItem[]>> => {
    const q: Record<string, string | number | boolean> = { page: params.page ?? 0, size: params.size ?? 15 };
    if (params.sort) q.sort = params.sort;
    if (params.search) q.search = params.search;
    if (params.severities?.length) q.severities = params.severities.join(',');
    if (params.organizationIds?.length) q.organizationIds = params.organizationIds.join(',');
    if (params.assessmentTypeIds?.length) q.assessmentTypeIds = params.assessmentTypeIds.join(',');
    if (params.applicationId) q.applicationId = params.applicationId;
    if (params.applicationIds?.length) q.applicationIds = params.applicationIds.join(',');
    if (params.assessmentId) q.assessmentId = params.assessmentId;
    if (params.statuses?.length) q.statuses = params.statuses.join(',');
    if (params.includeClosed) q.includeClosed = true;
    if (params.openedFrom) q.openedFrom = params.openedFrom;
    if (params.openedTo) q.openedTo = params.openedTo;
    if (params.tracked !== undefined) q.tracked = params.tracked;
    if (params.statusGroup) q.statusGroup = params.statusGroup;
    if (params.slaState) q.slaState = params.slaState;
    if (params.exceptionState) q.exceptionState = params.exceptionState;
    if (params.remediationPlan) q.remediationPlan = params.remediationPlan;
    if (params.subOrganizationId) q.subOrganizationId = params.subOrganizationId;
    return api.get('/vulnerabilities', { params: q }).then(r => r.data as PagedApiResponse<VulnerabilityListItem[]>);
  },

  /** CSV of the whole filtered global list (server-side, unpaginated) — same filters as searchGlobal. */
  exportGlobalCsv: (params: {
    sort?: string; search?: string; severities?: string[];
    organizationIds?: string[]; assessmentTypeIds?: string[]; applicationId?: string; applicationIds?: string[]; assessmentId?: string;
    statuses?: string[]; includeClosed?: boolean; openedFrom?: string; openedTo?: string;
    tracked?: boolean; statusGroup?: string; slaState?: string; exceptionState?: string; remediationPlan?: string; subOrganizationId?: string;
  }): Promise<Blob> => {
    const q: Record<string, string | boolean> = {};
    if (params.sort) q.sort = params.sort;
    if (params.search) q.search = params.search;
    if (params.severities?.length) q.severities = params.severities.join(',');
    if (params.organizationIds?.length) q.organizationIds = params.organizationIds.join(',');
    if (params.assessmentTypeIds?.length) q.assessmentTypeIds = params.assessmentTypeIds.join(',');
    if (params.applicationId) q.applicationId = params.applicationId;
    if (params.applicationIds?.length) q.applicationIds = params.applicationIds.join(',');
    if (params.assessmentId) q.assessmentId = params.assessmentId;
    if (params.statuses?.length) q.statuses = params.statuses.join(',');
    if (params.includeClosed) q.includeClosed = true;
    if (params.openedFrom) q.openedFrom = params.openedFrom;
    if (params.openedTo) q.openedTo = params.openedTo;
    if (params.tracked !== undefined) q.tracked = params.tracked;
    if (params.statusGroup) q.statusGroup = params.statusGroup;
    if (params.slaState) q.slaState = params.slaState;
    if (params.exceptionState) q.exceptionState = params.exceptionState;
    if (params.remediationPlan) q.remediationPlan = params.remediationPlan;
    if (params.subOrganizationId) q.subOrganizationId = params.subOrganizationId;
    return api.get('/vulnerabilities/export.csv', { params: q, responseType: 'blob' })
              .then(r => r.data as Blob);
  },

  /**
   * Adds a finding from another assessment to this one. An open source keeps its opened date and
   * status (the same live issue); a closed one comes across as a fresh occurrence. Either way the
   * new finding links back, and its screenshots are re-homed so they resolve for readers of the
   * target assessment.
   */
  carryForward: (assessmentId: string, sourceVulnerabilityId: string) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities/carry-forward/${sourceVulnerabilityId}`)
       .then(r => r.data as ApiResponse<Vulnerability>),

  /**
   * An assessment's findings as SARIF 2.1.0 or CycloneDX 1.6. The server names the file (it knows
   * the assessment name), so the caller reads it off Content-Disposition rather than guessing.
   */
  exportMachineReadable: (assessmentId: string, format: 'sarif' | 'cyclonedx'):
      Promise<{ blob: Blob; filename: string }> =>
    api.get(`/assessments/${assessmentId}/vulnerabilities/export`,
            { params: { format }, responseType: 'blob' })
       .then(r => ({
         blob: r.data as Blob,
         filename: filenameFromContentDisposition(r.headers['content-disposition'])
           ?? `vulnerabilities.${format === 'sarif' ? 'sarif' : 'cdx.json'}`,
       })),

  /** Composed remediation-stage view: every configured stage in order, with completions.
   *  The terminal (last) stage reflects the vulnerability's own closedAt. */
  getStageCompletions: (assessmentId: string, id: string) =>
    api.get(`/assessments/${assessmentId}/vulnerabilities/${id}/stage-completions`)
       .then(r => r.data as ApiResponse<VulnerabilityStageCompletion[]>),

  /** Mark the fix verified in a stage. Terminal stage closes the vulnerability; earlier stages
   *  record a completion and leave it open. Returns the refreshed composed view. */
  recordStageCompletion: (assessmentId: string, id: string, stageId: string) =>
    api.put(`/assessments/${assessmentId}/vulnerabilities/${id}/stage-completions/${stageId}`)
       .then(r => r.data as ApiResponse<VulnerabilityStageCompletion[]>),

  /** Clear a stage completion. Clearing the terminal stage reopens the vulnerability. */
  clearStageCompletion: (assessmentId: string, id: string, stageId: string) =>
    api.delete(`/assessments/${assessmentId}/vulnerabilities/${id}/stage-completions/${stageId}`)
       .then(r => r.data as ApiResponse<VulnerabilityStageCompletion[]>),

  /** Resolve one vulnerability by id alone (scoped), for the notification deep-link that carries no assessment id. */
  getByIdGlobal: (id: string) =>
    api.get(`/vulnerabilities/${id}`).then(r => r.data as ApiResponse<VulnerabilityListItem>),

  getById: (assessmentId: string, id: string) =>
    api.get(`/assessments/${assessmentId}/vulnerabilities/${id}`)
       .then(r => r.data as ApiResponse<Vulnerability>),

  create: (assessmentId: string, data: CreateVulnerabilityRequest) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities`, data)
       .then(r => r.data as ApiResponse<Vulnerability>),

  update: (assessmentId: string, id: string, data: UpdateVulnerabilityRequest) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${id}`, data)
       .then(r => r.data as ApiResponse<Vulnerability>),

  delete: (assessmentId: string, id: string) =>
    api.delete(`/assessments/${assessmentId}/vulnerabilities/${id}`)
       .then(r => r.data as ApiResponse<void>),

  getSubscribers: (assessmentId: string, vulnId: string) =>
    api.get(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/subscribers`)
       .then(r => r.data as ApiResponse<string[]>),

  addSubscriber: (assessmentId: string, vulnId: string, username: string) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/subscribers/${encodeURIComponent(username)}`)
       .then(r => r.data as ApiResponse<string[]>),

  removeSubscriber: (assessmentId: string, vulnId: string, username: string) =>
    api.delete(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/subscribers/${encodeURIComponent(username)}`)
       .then(r => r.data as ApiResponse<string[]>),

  addComment: (assessmentId: string, vulnId: string, content: string) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/comments`, { content })
       .then(r => r.data as ApiResponse<VulnerabilityComment[]>),

  deleteComment: (assessmentId: string, vulnId: string, commentId: string) =>
    api.delete(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/comments/${commentId}`)
       .then(r => r.data as ApiResponse<VulnerabilityComment[]>),

  updateStatus: (assessmentId: string, vulnId: string, status: string) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/status`, { status })
       .then(r => r.data as ApiResponse<Vulnerability>),

  updateFields: (assessmentId: string, vulnId: string, fields: UpdateVulnerabilityRequest) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/fields`, fields)
       .then(r => r.data as ApiResponse<Vulnerability>),

  /** Assign, reassign (userId) or clear (null) the person accountable for the fix.
   *  Internal users only — the backend 403s an external caller regardless of permissions. */
  updateRemediationOwner: (assessmentId: string, vulnId: string, userId: string | null) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/remediation-owner`, { userId })
       .then(r => r.data as ApiResponse<Vulnerability>),

  /** Set or clear the planned remediation date and/or the remediation plan; only the fields given
   *  change. Internal users only, on an open finding; allowed on finalized assessments. */
  updateRemediationPlan: (assessmentId: string, vulnId: string, body: UpdateRemediationPlanRequest) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/remediation-plan`, body)
       .then(r => r.data as ApiResponse<Vulnerability>),

  // ── Exception workflow ────────────────────────────────────────────────────

  updateException: (assessmentId: string, vulnId: string, data: UpdateVulnerabilityExceptionRequest) =>
    api.patch(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/exception`, data)
       .then(r => r.data as ApiResponse<Vulnerability>),

  prepareExceptionFile: (assessmentId: string, vulnId: string, fileName: string, contentType: string, fileSize: number) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/exception-files/prepare`,
             { fileName, contentType, fileSize })
       .then(r => r.data as ApiResponse<{ fileId: string; uploadUrl: string; storageKey: string }>),

  confirmExceptionFile: (assessmentId: string, vulnId: string, fileId: string, fileName: string, contentType: string, fileSize: number) =>
    api.post(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/exception-files`,
             { fileId, fileName, contentType, fileSize })
       .then(r => r.data as ApiResponse<AssessmentFile>),

  /** Origin-relative URL the browser streams the exception file from. */
  getExceptionFileDownloadUrl: (assessmentId: string, vulnId: string, fileId: string): string =>
    fileUrls.exceptionFile(assessmentId, vulnId, fileId),

  deleteExceptionFile: (assessmentId: string, vulnId: string, fileId: string) =>
    api.delete(`/assessments/${assessmentId}/vulnerabilities/${vulnId}/exception-files/${fileId}`)
       .then(r => r.data as ApiResponse<void>),
};

export const inlineImagesApi = {
  /**
   * Uploads a reusable image for a content template or default vulnerability. Not scoped to an
   * assessment: it is readable by any authenticated user, and is copied into an assessment when
   * the template is used there, so the assessment's copy cannot change underneath it later.
   */
  uploadLibrary: async (file: File): Promise<ApiResponse<{ id: string; url: string }>> => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await api.post('/inline-images/library', formData,
      { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  upload: async (
    assessmentId: string,
    file: File
  ): Promise<ApiResponse<{ id: string; url: string }>> => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await api.post(
      `/assessments/${assessmentId}/inline-images`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return response.data;
  },
};

export const entityFieldsApi = {
  getConfig: async (scope: FieldScope): Promise<ApiResponse<EntityFieldConfig>> => {
    const response = await api.get<ApiResponse<EntityFieldConfig>>(`/entity-fields/${scope}`);
    return response.data;
  },

  updateConfig: async (scope: FieldScope, fieldDefinitions: UserDefinedField[]): Promise<ApiResponse<EntityFieldConfig>> => {
    const response = await api.put<ApiResponse<EntityFieldConfig>>(`/entity-fields/${scope}`, { fieldDefinitions });
        return response.data;
  },
};

/** User custom fields. Served only by the enterprise edition. */
export const userFieldsApi = {
  getConfig: async (): Promise<ApiResponse<UserDefinedField[]>> => {
    const response = await api.get<ApiResponse<UserDefinedField[]>>('/admin/user-fields');
    return response.data;
  },

  updateConfig: async (fields: UserDefinedField[]): Promise<ApiResponse<UserDefinedField[]>> => {
    const response = await api.put<ApiResponse<UserDefinedField[]>>('/admin/user-fields', { fieldDefinitions: fields });
    return response.data;
  },

  getValues: async (userId: string): Promise<ApiResponse<UserFieldValues>> => {
    const response = await api.get<ApiResponse<UserFieldValues>>(`/users/${userId}/field-values`);
    return response.data;
  },

  updateValues: async (userId: string, values: Record<string, string>): Promise<ApiResponse<UserFieldValues>> => {
    const response = await api.put<ApiResponse<UserFieldValues>>(`/users/${userId}/field-values`, { values });
    return response.data;
  },
};

export const regionConfigApi = {
  getRegions: async (): Promise<string[]> => {
    const response = await api.get<ApiResponse<string[]>>('/config/regions');
    return response.data.data ?? [];
  },

  updateRegions: async (regions: string[]): Promise<string[]> => {
    const response = await api.put<ApiResponse<string[]>>('/config/regions', regions);
    return response.data.data ?? [];
  },
};

export const peerReviewsApi = {
  getQueue: async (page = 0, size = 20, sort = ''): Promise<PagedApiResponse<PeerReview[]>> => {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (sort) params.set('sort', sort);
    const response = await api.get<PagedApiResponse<PeerReview[]>>(
      `/peer-reviews/queue?${params.toString()}`
    );
    return response.data;
  },

  getByAssessment: async (assessmentId: string): Promise<ApiResponse<PeerReview[]>> => {
    const response = await api.get<ApiResponse<PeerReview[]>>(
      `/assessments/${assessmentId}/peer-reviews`
    );
    return response.data;
  },

  getById: async (reviewId: string): Promise<ApiResponse<PeerReview>> => {
    const response = await api.get<ApiResponse<PeerReview>>(`/peer-reviews/${reviewId}`);
    return response.data;
  },

  submit: async (assessmentId: string): Promise<ApiResponse<PeerReview>> => {
    const response = await api.post<ApiResponse<PeerReview>>(
      `/assessments/${assessmentId}/peer-reviews/submit`
    );
    return response.data;
  },

  start: async (reviewId: string): Promise<ApiResponse<PeerReview>> => {
    const response = await api.post<ApiResponse<PeerReview>>(`/peer-reviews/${reviewId}/start`);
    return response.data;
  },

  update: async (reviewId: string, data: UpdatePeerReviewRequest): Promise<ApiResponse<PeerReview>> => {
    const response = await api.put<ApiResponse<PeerReview>>(`/peer-reviews/${reviewId}`, data);
    return response.data;
  },

  complete: async (reviewId: string): Promise<ApiResponse<PeerReview>> => {
    const response = await api.post<ApiResponse<PeerReview>>(`/peer-reviews/${reviewId}/complete`);
    return response.data;
  },

  /**
   * Take or refresh the caller's lock on one editable region. `fieldId` is a composite key
   * built by the page (see `lockKey` in PeerReviewEditor), so it is encoded rather than
   * interpolated raw. Rejects with 409 when another reviewer is in that region.
   */
  acquireLock: async (reviewId: string, fieldId: string): Promise<void> => {
    await api.post(`/peer-reviews/${reviewId}/fields/${encodeURIComponent(fieldId)}/lock`);
  },

  releaseLock: async (reviewId: string, fieldId: string): Promise<void> => {
    await api.delete(`/peer-reviews/${reviewId}/fields/${encodeURIComponent(fieldId)}/lock`);
  },

  accept: async (reviewId: string, acceptedChanges: AcceptPeerReviewRequest): Promise<ApiResponse<PeerReview>> => {
    const response = await api.post<ApiResponse<PeerReview>>(
      `/peer-reviews/${reviewId}/accept`,
      acceptedChanges
    );
    return response.data;
  },

  reject: async (reviewId: string): Promise<ApiResponse<PeerReview>> => {
    const response = await api.post<ApiResponse<PeerReview>>(`/peer-reviews/${reviewId}/reject`);
    return response.data;
  },
};

/** @mention candidates for the editor's autocomplete — see UserController#getMentionableUsers. */
export const mentionsApi = {
  getCandidates: async (
    search: string,
    context?: { vulnerabilityId?: string; applicationId?: string }
  ): Promise<ApiResponse<MentionableUser[]>> => {
    const params: Record<string, string> = {};
    if (search) params.search = search;
    if (context?.vulnerabilityId) params.vulnerabilityId = context.vulnerabilityId;
    if (context?.applicationId) params.applicationId = context.applicationId;
    const response = await api.get<ApiResponse<MentionableUser[]>>('/users/mentionable', { params });
    return response.data;
  },
};

export const terminologyApi = {
  /** Readable by any signed-in user — these labels are on nearly every screen. */
  getConfig: async (): Promise<ApiResponse<TerminologyConfig>> =>
    (await api.get<ApiResponse<TerminologyConfig>>('/config/terminology')).data,

  updateConfig: async (config: TerminologyConfig): Promise<ApiResponse<TerminologyConfig>> =>
    (await api.put<ApiResponse<TerminologyConfig>>('/config/terminology', config)).data,
};

export const passwordPolicyApi = {
  /** Readable by any signed-in user: password fields have to show the rules they enforce. */
  getPolicy: async (): Promise<ApiResponse<PasswordPolicy>> =>
    (await api.get<ApiResponse<PasswordPolicy>>('/config/password-policy')).data,

  updatePolicy: async (policy: PasswordPolicy): Promise<ApiResponse<PasswordPolicy>> =>
    (await api.put<ApiResponse<PasswordPolicy>>('/config/password-policy', policy)).data,
};

export const workflowConfigApi = {
  getConfig: async (): Promise<ApiResponse<AssessmentWorkflowConfig>> => {
    const response = await api.get<ApiResponse<AssessmentWorkflowConfig>>('/config/assessment-workflow');
    return response.data;
  },

  updateConfig: async (config: AssessmentWorkflowConfig): Promise<ApiResponse<AssessmentWorkflowConfig>> => {
    const response = await api.put<ApiResponse<AssessmentWorkflowConfig>>('/config/assessment-workflow', config);
    return response.data;
  },
};

/** Assessment workflows. Reads need a signed-in user; usage and every write need config:write. */
export const workflowsApi = {
  list: async (includeArchived = false): Promise<ApiResponse<Workflow[]>> => {
    const response = await api.get<ApiResponse<Workflow[]>>('/workflows', { params: { includeArchived } });
    return response.data;
  },

  usage: async (): Promise<ApiResponse<WorkflowUsage[]>> => {
    const response = await api.get<ApiResponse<WorkflowUsage[]>>('/workflows/usage');
    return response.data;
  },

  get: async (id: string): Promise<ApiResponse<Workflow>> => {
    const response = await api.get<ApiResponse<Workflow>>(`/workflows/${encodeURIComponent(id)}`);
    return response.data;
  },

  create: async (request: CreateWorkflowRequest): Promise<ApiResponse<Workflow>> => {
    const response = await api.post<ApiResponse<Workflow>>('/workflows', request);
    return response.data;
  },

  update: async (id: string, request: UpdateWorkflowRequest): Promise<ApiResponse<Workflow>> => {
    const response = await api.put<ApiResponse<Workflow>>(`/workflows/${encodeURIComponent(id)}`, request);
    return response.data;
  },

  archive: async (id: string): Promise<ApiResponse<Workflow>> => {
    const response = await api.post<ApiResponse<Workflow>>(`/workflows/${encodeURIComponent(id)}/archive`);
    return response.data;
  },

  unarchive: async (id: string): Promise<ApiResponse<Workflow>> => {
    const response = await api.post<ApiResponse<Workflow>>(`/workflows/${encodeURIComponent(id)}/unarchive`);
    return response.data;
  },

  delete: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/workflows/${encodeURIComponent(id)}`);
    return response.data;
  },
};

export const reportsApi = {
  generate: async (assessmentId: string): Promise<ApiResponse<void>> => {
    const response = await api.post<ApiResponse<void>>(`/reports/${assessmentId}/generate`);
    return response.data;
  },

  uploadReport: async (assessmentId: string, file: File): Promise<ApiResponse<void>> => {
    const formData = new FormData();
    formData.append('file', file);

    const response = await api.post<ApiResponse<void>>(
      `/reports/${assessmentId}/upload`,
      formData,
      {
        headers: {
          'Content-Type': 'multipart/form-data',
        },
      }
    );
    return response.data;
  },

  /** Origin-relative URL the browser streams the generated report from. */
  getDownloadUrl: (assessmentId: string, type?: string): string =>
    fileUrls.report(assessmentId, type ?? 'DOCX'),

  getDocuments: async (assessmentId: string): Promise<ApiResponse<ReportDocuments>> => {
    const response = await api.get<ApiResponse<ReportDocuments>>(`/reports/${assessmentId}/documents`);
    return response.data;
  },

  generateRetest: async (assessmentId: string): Promise<ApiResponse<void>> => {
    const response = await api.post<ApiResponse<void>>(`/reports/${assessmentId}/retest/generate`);
    return response.data;
  },

  getPdf: async (assessmentId: string): Promise<Blob> => {
    const response = await api.get(`/reports/${assessmentId}/pdf`, { responseType: 'blob' });
    return response.data as Blob;
  },
};

export const checklistTemplatesApi = {
  getAll: async (assessmentTypeId?: string): Promise<ApiResponse<ChecklistTemplate[]>> => {
    const url = assessmentTypeId
      ? `/checklist-templates?assessmentTypeId=${assessmentTypeId}`
      : '/checklist-templates';
    const response = await api.get<ApiResponse<ChecklistTemplate[]>>(url);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<ChecklistTemplate>> => {
    const response = await api.get<ApiResponse<ChecklistTemplate>>(`/checklist-templates/${id}`);
    return response.data;
  },

  create: async (data: CreateChecklistTemplateRequest): Promise<ApiResponse<ChecklistTemplate>> => {
    const response = await api.post<ApiResponse<ChecklistTemplate>>('/checklist-templates', data);
    return response.data;
  },

  update: async (id: string, data: UpdateChecklistTemplateRequest): Promise<ApiResponse<ChecklistTemplate>> => {
    const response = await api.put<ApiResponse<ChecklistTemplate>>(`/checklist-templates/${id}`, data);
    return response.data;
  },

  delete: async (id: string): Promise<void> => {
    await api.delete(`/checklist-templates/${id}`);
  },
};

export const assessmentChecklistsApi = {
  getByAssessment: async (assessmentId: string): Promise<ApiResponse<AssessmentChecklist[]>> => {
    const response = await api.get<ApiResponse<AssessmentChecklist[]>>(
      `/assessments/${assessmentId}/checklists`
    );
    return response.data;
  },

  add: async (assessmentId: string, data: AddAssessmentChecklistRequest): Promise<ApiResponse<AssessmentChecklist>> => {
    const response = await api.post<ApiResponse<AssessmentChecklist>>(
      `/assessments/${assessmentId}/checklists`,
      data
    );
    return response.data;
  },

  update: async (
    assessmentId: string,
    checklistId: string,
    data: UpdateAssessmentChecklistRequest
  ): Promise<ApiResponse<AssessmentChecklist>> => {
    const response = await api.put<ApiResponse<AssessmentChecklist>>(
      `/assessments/${assessmentId}/checklists/${checklistId}`,
      data
    );
    return response.data;
  },

  remove: async (assessmentId: string, checklistId: string): Promise<void> => {
    await api.delete(`/assessments/${assessmentId}/checklists/${checklistId}`);
  },
};

export const surveyTemplatesApi = {
  getAll: async (active?: boolean): Promise<ApiResponse<SurveyTemplate[]>> => {
    const url = active ? '/survey-templates?active=true' : '/survey-templates';
    const response = await api.get<ApiResponse<SurveyTemplate[]>>(url);
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<SurveyTemplate>> => {
    const response = await api.get<ApiResponse<SurveyTemplate>>(`/survey-templates/${id}`);
    return response.data;
  },

  create: async (data: CreateSurveyTemplateRequest): Promise<ApiResponse<SurveyTemplate>> => {
    const response = await api.post<ApiResponse<SurveyTemplate>>('/survey-templates', data);
    return response.data;
  },

  update: async (id: string, data: UpdateSurveyTemplateRequest): Promise<ApiResponse<SurveyTemplate>> => {
    const response = await api.put<ApiResponse<SurveyTemplate>>(`/survey-templates/${id}`, data);
    return response.data;
  },

  delete: async (id: string): Promise<void> => {
    await api.delete(`/survey-templates/${id}`);
  },
};

export const assessmentSurveysApi = {
  getByAssessment: async (assessmentId: string): Promise<ApiResponse<AssessmentSurveyRequest[]>> => {
    const response = await api.get<ApiResponse<AssessmentSurveyRequest[]>>(
      `/assessments/${assessmentId}/surveys`
    );
    return response.data;
  },

  add: async (assessmentId: string, data: AddAssessmentSurveyRequest): Promise<ApiResponse<AssessmentSurveyRequest>> => {
    const response = await api.post<ApiResponse<AssessmentSurveyRequest>>(
      `/assessments/${assessmentId}/surveys`,
      data
    );
    return response.data;
  },

  remove: async (assessmentId: string, requestId: string): Promise<void> => {
    await api.delete(`/assessments/${assessmentId}/surveys/${requestId}`);
  },
};

export const applicationSurveysApi = {
  list: async (applicationId: string): Promise<ApiResponse<ApplicationSurvey[]>> => {
    const response = await api.get<ApiResponse<ApplicationSurvey[]>>(
      `/applications/${applicationId}/surveys`
    );
    return response.data;
  },

  get: async (applicationId: string, surveyId: string): Promise<ApiResponse<ApplicationSurvey>> => {
    const response = await api.get<ApiResponse<ApplicationSurvey>>(
      `/applications/${applicationId}/surveys/${surveyId}`
    );
    return response.data;
  },

  update: async (
    applicationId: string,
    surveyId: string,
    data: UpdateApplicationSurveyRequest
  ): Promise<ApiResponse<ApplicationSurvey>> => {
    const response = await api.put<ApiResponse<ApplicationSurvey>>(
      `/applications/${applicationId}/surveys/${surveyId}`,
      data
    );
    return response.data;
  },

  remove: async (applicationId: string, surveyId: string): Promise<void> => {
    await api.delete(`/applications/${applicationId}/surveys/${surveyId}`);
  },
};

export const azureUsersApi = {
  // Azure (Entra ID) directory lookup for the user-create typeahead (SAML2 tenants)
  enabled: () =>
    api.get<ApiResponse<{ enabled: boolean }>>('/sso/azure/users/enabled').then(r => r.data),
  search: (query: string) =>
    api.get<ApiResponse<AzureDirectoryUser[]>>('/sso/azure/users', { params: { query } }).then(r => r.data),
};

export const ssoConfigApi = {
  getConfig: () =>
    api.get<ApiResponse<SsoConfig>>('/admin/sso-config').then(r => r.data),
  updateConfig: (data: Partial<SsoConfig>) =>
    api.put<ApiResponse<SsoConfig>>('/admin/sso-config', data).then(r => r.data),
  testSaml2: (config?: { idpMetadataUrl?: string }) =>
    api.post<ApiResponse<{ success: boolean; message: string; details?: string }>>('/admin/sso-config/test-saml2', config || {}).then(r => r.data),
  testOidc: (config?: { issuerUri?: string }) =>
    api.post<ApiResponse<{ success: boolean; message: string; details?: string }>>('/admin/sso-config/test-oidc', config || {}).then(r => r.data),
  testGithub: (config?: { baseUrl?: string }) =>
    api.post<ApiResponse<{ success: boolean; message: string; details?: string }>>('/admin/sso-config/test-github', config || {}).then(r => r.data),
  getStatus: () =>
    api.get<ApiResponse<SsoStatus>>('/auth/sso/status').then(r => r.data),
};

export const notebookApi = {
  getTree: (appId: string) =>
    api.get<ApiResponse<NotebookNode[]>>(`/applications/${appId}/notebook`).then(r => r.data),

  search: (appId: string, params: { q?: string; createdById?: string; from?: string; to?: string }) =>
    api.get<ApiResponse<NotebookSearchResult[]>>(`/applications/${appId}/notebook/search`, { params }).then(r => r.data),

  getNode: (nodeId: string) =>
    api.get<ApiResponse<NotebookNode>>(`/notebook/nodes/${nodeId}`).then(r => r.data),

  createNode: (appId: string, data: CreateNotebookNodeRequest) =>
    api.post<ApiResponse<NotebookNode>>(`/applications/${appId}/notebook/nodes`, data).then(r => r.data),

  updateNode: (nodeId: string, data: UpdateNotebookNodeRequest) =>
    api.put<ApiResponse<NotebookNode>>(`/notebook/nodes/${nodeId}`, data).then(r => r.data),

  deleteNode: (nodeId: string) =>
    api.delete<ApiResponse<void>>(`/notebook/nodes/${nodeId}`).then(r => r.data),

  moveNode: (nodeId: string, data: MoveNotebookNodeRequest) =>
    api.put<ApiResponse<NotebookNode>>(`/notebook/nodes/${nodeId}/move`, data).then(r => r.data),

  prepareFile: (nodeId: string, data: { fileName: string; contentType: string; fileSize: number }) =>
    api.post<ApiResponse<{ fileId: string; uploadUrl: string }>>(`/notebook/nodes/${nodeId}/files/prepare`, data).then(r => r.data),

  confirmFile: (nodeId: string, data: { fileId: string; fileName: string; contentType: string; fileSize: number }) =>
    api.post<ApiResponse<NotebookAttachment>>(`/notebook/nodes/${nodeId}/files/confirm`, data).then(r => r.data),

  /** Origin-relative URL the browser streams the attachment from. */
  getFileDownloadUrl: (nodeId: string, fileId: string): string =>
    fileUrls.notebookFile(nodeId, fileId),

  deleteFile: (nodeId: string, fileId: string) =>
    api.delete<ApiResponse<void>>(`/notebook/nodes/${nodeId}/files/${fileId}`).then(r => r.data),
};

// Lightweight queue sizes for the sidebar badges — each call reuses the
// corresponding scoped list endpoint, so counts match what the page shows.
export const queueCountsApi = {
  activeAssessments: (): Promise<number> =>
    api.get('/assessments/summary')
      .then(r => (r.data?.data?.active as number | undefined) ?? 0),

  /**
   * The same summary, keeping the per-type breakdown as well: one call serves the Your Assessments
   * badge and every assessment type's badge, because the server derives both from one grouped
   * query. Scoped to the caller like the overall count, so each badge matches the page it opens.
   */
  assessmentSummary: (): Promise<{ active: number; activeByType: Record<string, number> }> =>
    api.get('/assessments/summary').then(r => ({
      active: (r.data?.data?.active as number | undefined) ?? 0,
      activeByType: (r.data?.data?.activeByType as Record<string, number> | undefined) ?? {},
    })),

  peerReviewQueue: (): Promise<number> =>
    api.get('/peer-reviews/queue', { params: { page: 0, size: 1 } })
      .then(r => r.data?.pagination?.totalElements ?? 0),

  // Open retests assigned to the current user — completed (PASSED/FAILED) and
  // CANCELLED ones are history, and other people's retests aren't your queue
  openRetests: (): Promise<number> =>
    api.get('/retests', { params: { assignedToMe: true, status: 'REQUESTED,SCHEDULED,IN_PROGRESS' } })
      .then(r => ((r.data?.data as unknown[] | undefined)?.length ?? 0)),

  // Open items on one remediation alerts page: the Total badge of its queue summary.
  remediationAlerts: (type: 'VULNERABILITY' | 'RETEST'): Promise<number> =>
    api.get('/remediation/queue-summary', { params: { type } })
      .then(r => (r.data?.data?.total as number | undefined) ?? 0),

  // Findings past their SLA, summed across severities. Reuses the vulnerabilities summary
  // (already scoped server-side) rather than a dedicated count endpoint — the `pastDue`
  // bucket is exactly the "Outside SLA" figure the /vulnerabilities page shows.
  pastDueVulnerabilities: (): Promise<number> =>
    api.get('/vulnerabilities/summary')
      .then(r => Object.values((r.data?.data?.pastDue ?? {}) as Record<string, number>)
                       .reduce((sum, n) => sum + (n || 0), 0)),
};

export const remediationApi = {
  /**
   * One page of the interleaved remediation queue (vulnerabilities + retests), server-ordered and
   * scoped. The optional filters mirror the vulnerabilities list's header; org/application ones are
   * intersected with the caller's scope server-side.
   */
  getQueue: (params: {
    page?: number; size?: number; sort?: string; search?: string;
    severities?: string[]; organizationIds?: string[]; applicationIds?: string[]; assessmentIds?: string[];
    statuses?: string[]; type?: string;
    /** Also show retests that have already been verified (PASSED/FAILED). */
    includeCompletedRetests?: boolean;
    /** Stat-badge buckets (PAST_DUE, DUE_SOON, RETEST_REQUESTED, RETEST_SCHEDULED, RETEST_IN_PROGRESS). */
    buckets?: string[];
  }): Promise<PagedApiResponse<RemediationQueueRow[]>> => {
    const q: Record<string, string | number> = { page: params.page ?? 0, size: params.size ?? 20 };
    if (params.sort) q.sort = params.sort;
    if (params.search) q.search = params.search;
    if (params.severities?.length) q.severities = params.severities.join(',');
    if (params.organizationIds?.length) q.organizationIds = params.organizationIds.join(',');
    if (params.applicationIds?.length) q.applicationIds = params.applicationIds.join(',');
    if (params.assessmentIds?.length) q.assessmentIds = params.assessmentIds.join(',');
    if (params.statuses?.length) q.statuses = params.statuses.join(',');
    if (params.type) q.type = params.type;
    if (params.includeCompletedRetests) q.includeCompletedRetests = 'true';
    if (params.buckets?.length) q.buckets = params.buckets.join(',');
    return api.get('/remediation/queue', { params: q }).then(r => r.data as PagedApiResponse<RemediationQueueRow[]>);
  },

  /** CSV of the whole filtered queue (server-side, unpaginated) — same filters as getQueue, plus
   *  each retest's completed date / result / verifier, which the table has no column for. */
  exportQueueCsv: (params: {
    sort?: string; search?: string;
    severities?: string[]; organizationIds?: string[]; applicationIds?: string[]; assessmentIds?: string[];
    statuses?: string[]; type?: string; includeCompletedRetests?: boolean; buckets?: string[];
  }): Promise<Blob> => {
    const q: Record<string, string> = {};
    if (params.sort) q.sort = params.sort;
    if (params.search) q.search = params.search;
    if (params.severities?.length) q.severities = params.severities.join(',');
    if (params.organizationIds?.length) q.organizationIds = params.organizationIds.join(',');
    if (params.applicationIds?.length) q.applicationIds = params.applicationIds.join(',');
    if (params.assessmentIds?.length) q.assessmentIds = params.assessmentIds.join(',');
    if (params.statuses?.length) q.statuses = params.statuses.join(',');
    if (params.type) q.type = params.type;
    if (params.includeCompletedRetests) q.includeCompletedRetests = 'true';
    if (params.buckets?.length) q.buckets = params.buckets.join(',');
    return api.get('/remediation/export.csv', { params: q, responseType: 'blob' })
              .then(r => r.data as Blob);
  },

  /** Stat-badge counts for the queue under the same filters as getQueue. The server ignores
   *  buckets and includeCompletedRetests, so they aren't accepted here. */
  summary: (params: {
    search?: string;
    severities?: string[]; organizationIds?: string[]; applicationIds?: string[]; assessmentIds?: string[];
    statuses?: string[]; type?: string;
  }): Promise<ApiResponse<RemediationQueueSummary>> => {
    const q: Record<string, string> = {};
    if (params.search) q.search = params.search;
    if (params.severities?.length) q.severities = params.severities.join(',');
    if (params.organizationIds?.length) q.organizationIds = params.organizationIds.join(',');
    if (params.applicationIds?.length) q.applicationIds = params.applicationIds.join(',');
    if (params.assessmentIds?.length) q.assessmentIds = params.assessmentIds.join(',');
    if (params.statuses?.length) q.statuses = params.statuses.join(',');
    if (params.type) q.type = params.type;
    return api.get('/remediation/queue-summary', { params: q })
              .then(r => r.data as ApiResponse<RemediationQueueSummary>);
  },
};

export const retestApi = {
  create: (assessmentId: string, data: CreateRetestRequest) =>
    api.post(`/assessments/${assessmentId}/retests`, data)
       .then(r => r.data as ApiResponse<Retest>),

  getByAssessment: (assessmentId: string) =>
    api.get(`/assessments/${assessmentId}/retests`)
       .then(r => r.data as ApiResponse<Retest[]>),

  getAll: (params?: { assignedToMe?: boolean; status?: string; vulnerabilityId?: string }) =>
    api.get('/retests', { params })
       .then(r => r.data as ApiResponse<Retest[]>),

  /** Assessments with at least one completed retest and a retest template, ready to have their
   *  retest report (re)generated. Backs the retest-report ready list. */
  getReadyForReport: () =>
    api.get('/retests/ready-for-report')
       .then(r => r.data as ApiResponse<RetestReportReady[]>),

  getCalendar: (startDate: string, endDate: string) => {
    const start = startDate.includes('T') ? startDate : `${startDate}T00:00:00`;
    const end = endDate.includes('T') ? endDate : `${endDate}T23:59:59`;
    return api.get('/retests/calendar', { params: { startDate: start, endDate: end } })
              .then(r => r.data as ApiResponse<Retest[]>);
  },

  /** Per assessment, how many findings have no passed or failed retest. Out-of-scope ids are omitted. */
  getUntestedCounts: (assessmentIds: string[]) =>
    api.get('/retests/untested-counts', { params: { assessmentIds: assessmentIds.join(',') } })
       .then(r => r.data as ApiResponse<Record<string, number>>),

  getById: (id: string) =>
    api.get(`/retests/${id}`)
       .then(r => r.data as ApiResponse<Retest>),

  update: (id: string, data: UpdateRetestRequest) =>
    api.patch(`/retests/${id}`, data)
       .then(r => r.data as ApiResponse<Retest>),

  /** Takes over a scheduled or in-progress retest: it becomes assigned to the caller alone. */
  assignToMe: (id: string) =>
    api.post(`/retests/${id}/assign-to-me`)
       .then(r => r.data as ApiResponse<Retest>),

  complete: (id: string, data: CompleteRetestRequest) =>
    api.post(`/retests/${id}/complete`, data)
       .then(r => r.data as ApiResponse<Retest>),

  /** Calls a retest off: it moves to CANCELLED and stays on the finding's record. Open to
   *  staff and to the app owners who can request one, scoped server-side to their own apps. */
  cancel: (id: string) =>
    api.delete(`/retests/${id}`)
       .then(r => r.data as ApiResponse<void>),
};

export const emailConfigApi = {
  getConfig: () =>
    api.get<ApiResponse<EmailConfig>>('/admin/email-config').then(r => r.data),

  updateConfig: (data: UpdateEmailConfigRequest) =>
    api.put<ApiResponse<EmailConfig>>('/admin/email-config', data).then(r => r.data),

  test: (data: TestEmailRequest) =>
    api.post<ApiResponse<TestEmailResponse>>('/admin/email-config/test', data).then(r => r.data),
};

/**
 * Branding reads are public — the sign-in page needs its logo and background before
 * anyone has a session. Writes are super_admin only, enforced on the server.
 */
/**
 * Which capabilities this build includes.
 *
 * Read once per session by EditionContext — it changes only when the deployed
 * artifact changes, so there is nothing to poll for.
 */
export const editionApi = {
  get: () => api.get<ApiResponse<EditionStatus>>('/edition').then(r => r.data),
};

export const brandingApi = {
  get: () => api.get<ApiResponse<Branding>>('/branding').then(r => r.data),

  /** URL an asset id is served from. A fresh id per upload makes this self-busting. */
  assetUrl: (assetId: string) => `/api/v1/branding/assets/${assetId}`,

  uploadSlot: async (slot: BrandingAssetSlot, file: File) => {
    const form = new FormData();
    form.append('file', file);
    const response = await api.post<ApiResponse<{ assetId: string }>>(
      `/admin/branding/slots/${slot}`, form,
      { headers: { 'Content-Type': 'multipart/form-data' } },
    );
    return response.data;
  },

  clearSlot: (slot: BrandingAssetSlot) =>
    api.delete<ApiResponse<Branding>>(`/admin/branding/slots/${slot}`).then(r => r.data),

  updateSizes: (data: UpdateBrandingSizesRequest) =>
    api.put<ApiResponse<Branding>>('/admin/branding/sizes', data).then(r => r.data),

  addBackground: async (file: File) => {
    const form = new FormData();
    form.append('file', file);
    const response = await api.post<ApiResponse<{ assetId: string }>>(
      '/admin/branding/backgrounds', form,
      { headers: { 'Content-Type': 'multipart/form-data' } },
    );
    return response.data;
  },

  removeBackground: (assetId: string) =>
    api.delete<ApiResponse<Branding>>(`/admin/branding/backgrounds/${assetId}`).then(r => r.data),
};

export const emailNotificationConfigApi = {
  getConfig: () =>
    api.get<ApiResponse<EmailNotificationConfig>>('/admin/email-notification-config')
       .then(r => r.data),

  updateConfig: (data: UpdateEmailNotificationConfigRequest) =>
    api.put<ApiResponse<EmailNotificationConfig>>('/admin/email-notification-config', data)
       .then(r => r.data),
};

export const notificationPreferencesApi = {
  get: () =>
    api.get<ApiResponse<NotificationPreference[]>>('/users/me/notification-preferences')
       .then(r => r.data),

  update: (data: UpdateNotificationPreferencesRequest) =>
    api.put<ApiResponse<NotificationPreference[]>>('/users/me/notification-preferences', data)
       .then(r => r.data),
};

export const inboundEmailConfigApi = {
  getConfig: () =>
    api.get<ApiResponse<InboundEmailConfig>>('/admin/inbound-email-config').then(r => r.data),

  updateConfig: (data: UpdateInboundEmailConfigRequest) =>
    api.put<ApiResponse<InboundEmailConfig>>('/admin/inbound-email-config', data).then(r => r.data),

  test: () =>
    api.post<ApiResponse<TestEmailResponse>>('/admin/inbound-email-config/test').then(r => r.data),
};

export const mcpApi = {
  getConfig: () => api.get<ApiResponse<McpServerConfig>>('/admin/mcp-config').then(r => r.data),
  updateConfig: (data: { enabled?: boolean }) =>
    api.put<ApiResponse<McpServerConfig>>('/admin/mcp-config', data).then(r => r.data),
  getStatus: () => api.get<ApiResponse<McpStatus>>('/mcp/status').then(r => r.data),
};

export const aiConfigApi = {
  getProviders: () =>
    api.get<ApiResponse<AiProviderConfig[]>>('/admin/ai-config').then(r => r.data),

  createProvider: (data: SaveAiProviderConfigRequest) =>
    api.post<ApiResponse<AiProviderConfig>>('/admin/ai-config', data).then(r => r.data),

  updateProvider: (id: string, data: SaveAiProviderConfigRequest) =>
    api.put<ApiResponse<AiProviderConfig>>(`/admin/ai-config/${id}`, data).then(r => r.data),

  deleteProvider: (id: string) =>
    api.delete<ApiResponse<void>>(`/admin/ai-config/${id}`).then(r => r.data),

  makeDefault: (id: string) =>
    api.put<ApiResponse<AiProviderConfig>>(`/admin/ai-config/${id}/default`).then(r => r.data),

  clearDefault: (id: string) =>
    api.delete<ApiResponse<AiProviderConfig>>(`/admin/ai-config/${id}/default`).then(r => r.data),

  test: (data: TestAiProviderRequest) =>
    api.post<ApiResponse<TestAiProviderResponse>>('/admin/ai-config/test', data).then(r => r.data),

  getDelegatedKinds: () =>
    api.get<ApiResponse<DelegatedAiKind[]>>('/admin/ai-config/delegated-kinds').then(r => r.data),

  getPrompts: () =>
    api.get<ApiResponse<AiPromptTemplate[]>>('/admin/ai-config/prompts').then(r => r.data),

  createPrompt: (data: SaveAiPromptTemplateRequest) =>
    api.post<ApiResponse<AiPromptTemplate>>('/admin/ai-config/prompts', data).then(r => r.data),

  updatePrompt: (id: string, data: SaveAiPromptTemplateRequest) =>
    api.put<ApiResponse<AiPromptTemplate>>(`/admin/ai-config/prompts/${id}`, data).then(r => r.data),

  deletePrompt: (id: string) =>
    api.delete<ApiResponse<void>>(`/admin/ai-config/prompts/${id}`).then(r => r.data),

  getWebSearchConfig: () =>
    api.get<ApiResponse<WebSearchConfig>>('/admin/ai-config/web-search').then(r => r.data),

  updateWebSearchConfig: (data: UpdateWebSearchConfigRequest) =>
    api.put<ApiResponse<WebSearchConfig>>('/admin/ai-config/web-search', data).then(r => r.data),

  getAnonymizationConfig: () =>
    api.get<ApiResponse<AiAnonymizationConfig>>('/admin/ai-config/anonymization').then(r => r.data),

  updateAnonymizationConfig: (data: UpdateAiAnonymizationConfigRequest) =>
    api.put<ApiResponse<AiAnonymizationConfig>>('/admin/ai-config/anonymization', data).then(r => r.data),

  getLoggingConfig: () =>
    api.get<ApiResponse<AiLogConfig>>('/admin/ai-config/logging').then(r => r.data),

  updateLoggingConfig: (data: UpdateAiLogConfigRequest) =>
    api.put<ApiResponse<AiLogConfig>>('/admin/ai-config/logging', data).then(r => r.data),

  /** Daily token totals. Defaults to the start of last month through today. */
  getTokenUsage: (from?: string, to?: string) => {
    const params = new URLSearchParams();
    if (from) params.set('from', from);
    if (to) params.set('to', to);
    const qs = params.toString();
    return api
      .get<ApiResponse<AiTokenUsageDay[]>>(`/admin/ai-config/usage${qs ? `?${qs}` : ''}`)
      .then(r => r.data);
  },
};

/** Filters shared by the user access and user activity logs; ISO dates, empty values are not sent. */
export interface AccessLogFilters { from?: string; to?: string; username?: string; event?: string }
export interface ActivityLogFilters { from?: string; to?: string; username?: string; recordType?: string; q?: string }

/** Drops empty filters so they are left off the query string rather than sent as `from=`. */
function cleanFilters(filters: object): Record<string, string> {
  return Object.fromEntries(Object.entries(filters).filter(([, v]) => typeof v === 'string' && v !== ''));
}

export const auditLogsApi = {
  getRoleAssumptionLogs: (page: number, size: number) =>
    api.get<PagedApiResponse<RoleAssumptionLog[]>>(
      `/admin/logs/role-assumptions?${new URLSearchParams({ page: String(page), size: String(size) }).toString()}`)
      .then(r => r.data),

  getAiLogs: (page: number, size: number, username?: string, action?: string, sort?: string) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (username) params.set('username', username);
    if (action) params.set('action', action);
    if (sort) params.set('sort', sort);
    return api.get<PagedApiResponse<AiRequestLog[]>>(`/admin/logs/ai?${params.toString()}`).then(r => r.data);
  },

  getAiLog: (id: string) =>
    api.get<ApiResponse<AiRequestLog>>(`/admin/logs/ai/${id}`).then(r => r.data),

  getMcpLogs: (page: number, size: number,
               filters: { username?: string; toolName?: string; success?: boolean } = {}, sort?: string) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (filters.username) params.set('username', filters.username);
    if (filters.toolName) params.set('toolName', filters.toolName);
    if (filters.success !== undefined) params.set('success', String(filters.success));
    if (sort) params.set('sort', sort);
    return api.get<PagedApiResponse<McpToolCallLog[]>>(`/admin/logs/mcp?${params.toString()}`).then(r => r.data);
  },

  /** Retests verified in a window — `from`/`to` are ISO dates, inclusive. */
  getRetestLog: (params: {
    page?: number; size?: number; sort?: string;
    from?: string; to?: string; result?: 'PASS' | 'FAIL' | '';
  }) => {
    const q = new URLSearchParams({ page: String(params.page ?? 0), size: String(params.size ?? 25) });
    if (params.sort) q.set('sort', params.sort);
    if (params.from) q.set('from', params.from);
    if (params.to) q.set('to', params.to);
    if (params.result) q.set('result', params.result);
    return api.get<PagedApiResponse<RetestCompletionLog[]>>(`/admin/logs/retests?${q}`).then(r => r.data);
  },

  getRetestSummary: (from?: string, to?: string) => {
    const q = new URLSearchParams();
    if (from) q.set('from', from);
    if (to) q.set('to', to);
    return api.get<ApiResponse<RetestActivitySummary>>(`/admin/logs/retests/summary?${q}`).then(r => r.data);
  },

  getRetention: () =>
    api.get<ApiResponse<LogRetention>>('/admin/logs/retention').then(r => r.data),

  setRetention: (days: number) =>
    api.put<ApiResponse<LogRetention>>('/admin/logs/retention', { days }).then(r => r.data),

  getAccessLogs: (page: number, size: number, filters: AccessLogFilters = {}) =>
    api.get<PagedApiResponse<UserAccessLog[]>>('/admin/logs/access',
      { params: { page, size, ...cleanFilters(filters) } }).then(r => r.data),

  /** CSV of the same filters as the listing. A blob request carries the bearer token; a link would not. */
  exportAccessLogs: (filters: AccessLogFilters = {}) =>
    api.get('/admin/logs/access/export', { params: cleanFilters(filters), responseType: 'blob' })
      .then(r => r.data as Blob),

  getActivityLogs: (page: number, size: number, filters: ActivityLogFilters = {}) =>
    api.get<PagedApiResponse<UserActivityLog[]>>('/admin/logs/activity',
      { params: { page, size, ...cleanFilters(filters) } }).then(r => r.data),

  getActivityRecordTypes: () =>
    api.get<ApiResponse<string[]>>('/admin/logs/activity/record-types').then(r => r.data),

  exportActivityLogs: (filters: ActivityLogFilters = {}) =>
    api.get('/admin/logs/activity/export', { params: cleanFilters(filters), responseType: 'blob' })
      .then(r => r.data as Blob),
};

export const contentTemplatesApi = {
  /** Enabled templates for one editor scope — what the editor's template picker lists. */
  getForScope: (scope: ContentTemplateScope) =>
    api.get<ApiResponse<ContentTemplate[]>>(`/content-templates?scope=${scope}`).then(r => r.data),

  /** Every template, enabled or not — the Content Templates admin page. */
  getAll: () =>
    api.get<ApiResponse<ContentTemplate[]>>('/admin/content-templates').then(r => r.data),

  create: (data: SaveContentTemplateRequest) =>
    api.post<ApiResponse<ContentTemplate>>('/admin/content-templates', data).then(r => r.data),

  update: (id: string, data: SaveContentTemplateRequest) =>
    api.put<ApiResponse<ContentTemplate>>(`/admin/content-templates/${id}`, data).then(r => r.data),

  delete: (id: string) =>
    api.delete<ApiResponse<void>>(`/admin/content-templates/${id}`).then(r => r.data),
};

export const aiApi = {
  getPrompts: (scope: AiPromptScope) =>
    api.get<ApiResponse<AiPromptSummary[]>>(`/ai/prompts?scope=${scope}`).then(r => r.data),

  executePrompt: (data: ExecuteAiPromptRequest) =>
    api.post<ApiResponse<AiGenerationResponse>>('/ai/execute-prompt', data).then(r => r.data),

  ask: (data: AskAiRequest) =>
    api.post<ApiResponse<AiGenerationResponse>>('/ai/ask', data).then(r => r.data),

  suggestTitle: (data: SuggestAiTitleRequest) =>
    api.post<ApiResponse<AiGenerationResponse>>('/ai/suggest-title', data).then(r => r.data),
};

export const searchApi = {
  /** Global search. Pass the signal of the previous keystroke's controller to cancel it. */
  search: (q: string, signal?: AbortSignal) =>
    api.get<ApiResponse<GlobalSearchResult>>('/search', { params: { q }, signal }).then(r => r.data),
};

export const notificationsApi = {
  getAll: () =>
    api.get<ApiResponse<Notification[]>>('/notifications').then(r => r.data),

  getUnreadCount: () =>
    api.get<ApiResponse<number>>('/notifications/unread-count').then(r => r.data),

  markRead: (id: string) =>
    api.patch<ApiResponse<Notification>>(`/notifications/${id}/read`).then(r => r.data),

  markAllRead: () =>
    api.patch<ApiResponse<void>>('/notifications/read-all').then(r => r.data),

  delete: (id: string) =>
    api.delete<ApiResponse<void>>(`/notifications/${id}`).then(r => r.data),

  deleteAll: () =>
    api.delete<ApiResponse<void>>('/notifications').then(r => r.data),

  /** @mentions plus replies on threads the user follows — the Mentions dashboard feed. */
  getMentions: () =>
    api.get<ApiResponse<Notification[]>>('/notifications/mentions').then(r => r.data),

  getMentionsUnreadCount: () =>
    api.get<ApiResponse<number>>('/notifications/mentions/unread-count').then(r => r.data),

  /**
   * Clears the mentions feed only — assignments and retests stay in the bell. Pass a
   * target type to clear one section of the dashboard; 'OTHER' clears the rows that
   * carry no target (recorded before that context existed).
   */
  deleteAllMentions: (targetType?: NotificationTargetType | 'OTHER') =>
    api
      .delete<ApiResponse<void>>('/notifications/mentions', {
        params: targetType ? { targetType: targetType === 'OTHER' ? 'NONE' : targetType } : undefined,
      })
      .then(r => r.data),
};

export const applicationIdConfigApi = {
  getConfig: (): Promise<ApiResponse<ApplicationIdConfig>> => {
    return api.get<ApiResponse<ApplicationIdConfig>>('/admin/application-id-config').then(r => r.data);
  },

  updateConfig: (config: Partial<ApplicationIdConfig>): Promise<ApiResponse<ApplicationIdConfig>> => {
    return api.put<ApiResponse<ApplicationIdConfig>>('/admin/application-id-config', config).then(r => r.data);
  },

  getNextId: (): Promise<ApiResponse<string>> => {
    return api.get<ApiResponse<string>>('/admin/application-id-config/next').then(r => r.data);
  },

  getPreviewNext: (count = 5): Promise<ApiResponse<string[]>> => {
    return api.get<ApiResponse<string[]>>(`/admin/application-id-config/preview?count=${count}`).then(r => r.data);
  },
};

export default api;

/**
 * App Store administration. The mask sentinel for password config values —
 * echoing it back leaves the stored secret unchanged.
 */
export const EXTENSION_SECRET_MASK = '********';

export const extensionsApi = {
  getAll: async (): Promise<ApiResponse<Extension[]>> => {
    const response = await api.get<ApiResponse<Extension[]>>('/admin/extensions');
    return response.data;
  },

  getById: async (id: string): Promise<ApiResponse<Extension>> => {
    const response = await api.get<ApiResponse<Extension>>(`/admin/extensions/${id}`);
    return response.data;
  },

  getLogs: async (id: string): Promise<ApiResponse<ExtensionLog[]>> => {
    const response = await api.get<ApiResponse<ExtensionLog[]>>(`/admin/extensions/${id}/logs`);
    return response.data;
  },

  install: async (file: File): Promise<ApiResponse<Extension>> => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await api.post<ApiResponse<Extension>>('/admin/extensions/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    });
    return response.data;
  },

  upgrade: async (id: string, file: File): Promise<ApiResponse<Extension>> => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await api.post<ApiResponse<Extension>>(
      `/admin/extensions/${id}/upgrade`,
      formData,
      { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return response.data;
  },

  update: async (id: string, data: UpdateExtensionRequest): Promise<ApiResponse<Extension>> => {
    const response = await api.put<ApiResponse<Extension>>(`/admin/extensions/${id}`, data);
    return response.data;
  },

  updateConfig: async (id: string, values: Record<string, string>): Promise<ApiResponse<Extension>> => {
    const response = await api.put<ApiResponse<Extension>>(`/admin/extensions/${id}/config`, { values });
    return response.data;
  },

  uninstall: async (id: string): Promise<ApiResponse<void>> => {
    const response = await api.delete<ApiResponse<void>>(`/admin/extensions/${id}`);
    return response.data;
  },
};

/** Looks up applications held in an external system of record via inventory extensions. */
export const applicationInventoryApi = {
  search: async (params: { applicationId?: string; name?: string }): Promise<ApiResponse<ExternalApplication[]>> => {
    const response = await api.get<ApiResponse<ExternalApplication[]>>(
      '/applications/inventory-search',
      { params }
    );
    return response.data;
  },
};

/**
 * Public service status. `version` is the release tag stamped into the backend
 * image by the release workflow (APP_VERSION), or "dev" outside a release build.
 */
export interface ServiceStatus {
  status: string;
  version: string;
  startedAt: string;
  uptimeSeconds: number;
  uptime: string;
}

export const statusApi = {
  get: async (): Promise<ServiceStatus> => {
    const response = await api.get<ServiceStatus>('/status');
    return response.data;
  },
};

export const availabilityApi = {
  me: () => api.get<ApiResponse<UserAvailability>>('/availability/me').then(r => r.data),
  setMyRegion: (region: string | null) => api.put<ApiResponse<UserAvailability>>('/availability/me/region', { region }).then(r => r.data),
  addMyTimeOff: (b: { startDate: string; endDate: string; note?: string }) => api.post<ApiResponse<TimeOffEntry>>('/availability/me/time-off', b).then(r => r.data),
  updateMyTimeOff: (id: string, b: { startDate: string; endDate: string; note?: string }) => api.put<ApiResponse<TimeOffEntry>>(`/availability/me/time-off/${id}`, b).then(r => r.data),
  deleteMyTimeOff: (id: string) => api.delete<ApiResponse<void>>(`/availability/me/time-off/${id}`).then(r => r.data),
  user: (userId: string) => api.get<ApiResponse<UserAvailability>>(`/availability/users/${userId}`).then(r => r.data),
  setUserRegion: (userId: string, region: string | null) => api.put<ApiResponse<UserAvailability>>(`/availability/users/${userId}/region`, { region }).then(r => r.data),
  addUserTimeOff: (userId: string, b: { startDate: string; endDate: string; note?: string }) => api.post<ApiResponse<TimeOffEntry>>(`/availability/users/${userId}/time-off`, b).then(r => r.data),
  updateUserTimeOff: (userId: string, id: string, b: { startDate: string; endDate: string; note?: string }) => api.put<ApiResponse<TimeOffEntry>>(`/availability/users/${userId}/time-off/${id}`, b).then(r => r.data),
  deleteUserTimeOff: (userId: string, id: string) => api.delete<ApiResponse<void>>(`/availability/users/${userId}/time-off/${id}`).then(r => r.data),
  regions: () => api.get<ApiResponse<HolidayRegion[]>>('/availability/regions').then(r => r.data),
  blocks: () => api.get<ApiResponse<ScheduleBlock[]>>('/availability/blocks').then(r => r.data),
  createBlock: (b: ScheduleBlockRequest) => api.post<ApiResponse<ScheduleBlock>>('/availability/blocks', b).then(r => r.data),
  updateBlock: (id: string, b: ScheduleBlockRequest) => api.put<ApiResponse<ScheduleBlock>>(`/availability/blocks/${id}`, b).then(r => r.data),
  deleteBlock: (id: string) => api.delete<ApiResponse<void>>(`/availability/blocks/${id}`).then(r => r.data),
  calendar: (start: string, end: string) => api.get<ApiResponse<Unavailability[]>>('/availability/calendar', { params: { start, end } }).then(r => r.data),
  orgCalendar: (start: string, end: string) => api.get<ApiResponse<HolidayEntry[]>>('/availability/org-calendar', { params: { start, end } }).then(r => r.data),
  config: () => api.get<ApiResponse<{ defaultHolidayRegion: string | null }>>('/availability/config').then(r => r.data),
  setConfig: (defaultHolidayRegion: string | null) => api.put<ApiResponse<{ defaultHolidayRegion: string | null }>>('/availability/config', { defaultHolidayRegion }).then(r => r.data),
  regionHolidays: (region: string, year: number) => api.get<ApiResponse<RegionHolidays>>('/availability/regions/holidays', { params: { region, year } }).then(r => r.data),
  disableHoliday: (region: string, holidayKey: string) => api.post<ApiResponse<unknown>>('/availability/regions/overrides', { region, kind: 'DISABLED', holidayKey }).then(r => r.data),
  enableHoliday: (region: string, holidayKey: string) => api.delete<ApiResponse<void>>('/availability/regions/overrides', { params: { region, holidayKey } }).then(r => r.data),
  addCompanyDay: (region: string, startDate: string, endDate: string, name: string) => api.post<ApiResponse<unknown>>('/availability/regions/overrides', { region, kind: 'ADDED', date: startDate, endDate, name }).then(r => r.data),
  removeCompanyDay: (id: string) => api.delete<ApiResponse<void>>(`/availability/regions/overrides/${id}`).then(r => r.data),
};

export const vulnerabilityIdConfigApi = {
  get: (): Promise<VulnerabilityIdConfig> =>
    api.get<ApiResponse<VulnerabilityIdConfig>>('/admin/vulnerability-id-config').then(r => r.data.data as VulnerabilityIdConfig),

  update: (config: { prefix: string }): Promise<VulnerabilityIdConfig> =>
    api.put<ApiResponse<VulnerabilityIdConfig>>('/admin/vulnerability-id-config', config).then(r => r.data.data as VulnerabilityIdConfig),
};
