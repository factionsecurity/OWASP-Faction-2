export interface User {
  id: string;
  username: string;
  email: string;
  firstName: string;
  lastName: string;
  loginOption: 'NATIVE' | 'SAML2' | 'OPENID';
  roleIds: string[];
  teamIds?: string[];
  roles?: Role[];
  isInternal: boolean;
  organizationIds?: string[];
  subOrganizationIds?: string[];
  /** Display names for the ids above, same order; sub-org names are "Org / Sub-org". */
  organizationNames?: string[];
  subOrganizationNames?: string[];
  createdAt: string;
  lastLogin?: string;
  disabledAt?: string;
  deletedAt?: string;
  /** Consecutive failed sign-ins. Non-zero on a disabled account means a lockout, not an admin. */
  failedLoginAttempts?: number;
  profileImageId?: string | null;
}

export interface Role {
  id: string;
  name: string;
  description: string;
  permissions: string[];
  externalRole?: boolean;
}

/** One @mention candidate: just what the picker renders. */
export interface MentionableUser {
  username: string;
  displayName: string;
}

export interface PermissionInfo {
  permission: string;
  description: string;
}

export interface ResourcePermissions {
  resource: string;
  displayName: string;
  description: string;
  permissions: PermissionInfo[];
}

export type ApiKeyType = 'USER' | 'SYSTEM';

// READ_WRITE / READ_ONLY apply to user keys (authorities derived live from the owner);
// CUSTOM applies to system keys (an explicit stored permission list).
export type ApiKeyScope = 'READ_WRITE' | 'READ_ONLY' | 'CUSTOM';

export interface ApiKey {
  id: string;
  name: string;
  keyType: ApiKeyType;
  scope: ApiKeyScope;
  hint: string;
  permissions: string[];
  createdAt?: string;
  lastUsedAt?: string;
}

export interface CreateApiKeyRequest {
  name: string;
  scope?: ApiKeyScope; // omit for the READ_WRITE default
}

// The plaintext `key` is returned exactly once, at creation, and is never retrievable again.
export interface CreateApiKeyResponse {
  key: string;
  apiKey: ApiKey;
}

export interface CreateRoleRequest {
  name: string;
  description: string;
  permissions: string[];
  externalRole?: boolean;
}

export interface UpdateRoleRequest {
  name: string;
  description: string;
  permissions: string[];
  externalRole?: boolean;
}

export interface LoginRequest {
  username: string;
  password: string;
}

export interface LoginResponse {
  success: boolean;
  token: string;
  tokenType: string;
  expiresIn: number;
  userId: string;
  username: string;
  authorities: string[];
  roles?: string[];
  /** Staff account rather than a customer-side one; gates internal-only controls in the UI. */
  isInternal?: boolean;
}

export interface ApiResponse<T> {
  success: boolean;
  message?: string;
  data?: T;
  error?: string;
  timestamp?: string;
}

export interface PagedApiResponse<T> extends ApiResponse<T> {
  pagination?: {
    page: number;
    size: number;
    totalElements: number;
    totalPages: number;
    first: boolean;
    last: boolean;
    numberOfElements: number;
    empty: boolean;
  };
}

export interface CreateUserRequest {
  username: string;
  email: string;
  firstName: string;
  lastName: string;
  password: string;
  loginOption: 'NATIVE' | 'SAML2' | 'OPENID';
  roleIds: string[];
  teamIds?: string[];
  isInternal: boolean;
  organizationIds?: string[];
  subOrganizationIds?: string[];
}

export interface UpdateUserRequest {
  username: string;
  email: string;
  firstName: string;
  lastName: string;
  loginOption: 'NATIVE' | 'SAML2' | 'OPENID';
  roleIds: string[];
  teamIds?: string[];
  isInternal: boolean;
  organizationIds?: string[];
  subOrganizationIds?: string[];
  /**
   * Disable or re-enable the account. Omit to leave the current state alone — the server treats
   * null as "no change", so an ordinary edit cannot silently re-enable someone. Re-enabling also
   * clears the failed sign-in counter that a lockout left behind.
   */
  disabled?: boolean;
}

export interface Team {
  id: string;
  name: string;
  description: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateTeamRequest {
  name: string;
  description: string;
}

export interface UpdateTeamRequest {
  name: string;
  description: string;
}

export interface Campaign {
  id: string;
  name: string;
  isDefault: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateCampaignRequest {
  name: string;
}

export interface UpdateCampaignRequest {
  name?: string;
  isDefault?: boolean;
}

export interface AssessmentType {
  id: string;
  name: string;
  description: string;
  active: boolean;
  /** The workflow new assessments of this type are created under. */
  workflowId?: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateAssessmentTypeRequest {
  name: string;
  description: string;
  active: boolean;
  /** Omitted: Default Workflow. */
  workflowId?: string;
}

export interface UpdateAssessmentTypeRequest {
  name: string;
  description: string;
  active: boolean;
  /** Omitted: the type keeps its workflow. */
  workflowId?: string;
}

export interface AssignedUser {
  userId: string;
  displayName: string;
  email: string;
  accessLevel: 'READ' | 'WRITE';
}

export interface UserApplicationAssignment {
  applicationId: string;
  applicationName: string;
  organizationId?: string;
  accessLevel: 'READ' | 'WRITE';
}

export interface AssignUserRequest {
  userId: string;
  accessLevel: 'READ' | 'WRITE';
}

/**
 * A division within an organization (business unit, subsidiary, region) that applications can be
 * attributed to. Attribution only — the owning organization, and therefore who can see the
 * application, is unchanged.
 */
export interface SubOrganization {
  id: string;
  organizationId: string;
  /** Set only by the cross-organization directory listing (`subOrganizationsApi.listAll`). */
  organizationName?: string;
  name: string;
  description?: string;
  createdAt?: string;
  updatedAt?: string;
  /** Applications attributed to it; non-zero blocks deletion. */
  applicationCount: number;
}

export interface SubOrganizationRequest {
  name: string;
  description?: string;
}

export interface Organization {
  id: string;
  name: string;
  description: string;
  fieldDefinitions?: UserDefinedField[];
  fieldValues?: Record<string, string>;
  assignedUsers?: AssignedUser[];
  /** Internal users responsible for every finding under this organization's applications. */
  remediationOwnerIds?: string[];
  remediationOwners?: OrganizationRemediationOwner[];
}

export interface OrganizationRemediationOwner {
  userId: string;
  username: string;
  displayName: string;
  email: string;
}

export interface CreateOrganizationRequest {
  name: string;
  description: string;
  fieldValues?: Record<string, string>;
}

export interface UpdateOrganizationRequest {
  name: string;
  description: string;
  fieldValues?: Record<string, string>;
  /** Full replacement; omit to leave the list unchanged. */
  remediationOwnerIds?: string[];
}

export interface EntityFieldConfig {
  id?: string;
  scope: FieldScope;
  fieldDefinitions: UserDefinedField[];
  lastUpdatedBy?: string;
  updatedAt?: string;
}

/** Outcome of a CSV application sync: what was written, and which rows were not. */
export interface ApplicationImportResult {
  processed: number;
  created: number;
  updated: number;
  failed: number;
  /** Existing applications no row matched that an extension retired. */
  retired?: number;
  createdOrganizations: string[];
  /** Rendered as "Organization / Division". */
  createdSubOrganizations: string[];
  createdInternalUsers: string[];
  createdExternalUsers: string[];
  errors: { line: number; identifier?: string; message: string }[];
  /** Rows applied with something left out, e.g. a remediation owner that matched nobody. */
  warnings: { line: number; identifier?: string; message: string }[];
  /** The alternate layout the file was detected as; absent for the standard template. */
  format?: string;
  /** Rows left alone, e.g. a status change the uploader may not make. */
  skipped?: number;
}

/** One status change an upload would make that the uploader must confirm. */
export interface ApplicationImportDecommission {
  /** Empty for an application the file would create. */
  applicationId?: string;
  name: string;
  appId?: string;
  fileStatus?: string;
  factionStatus?: string;
  action: 'DECOMMISSION' | 'RESTORE';
  /** Why the row may be worth a second look, e.g. a possible rename; supplied by the server. */
  hint?: string | null;
}

/** Applications the sync refuses to proceed past. */
export interface ApplicationImportRefusal {
  message: string;
  /** True when an authorized uploader can proceed by acknowledging the applications. */
  overridable: boolean;
  /** The text of that acknowledgement, supplied by the extension; a generic one is used when absent. */
  overrideLabel?: string | null;
  applications: { applicationId?: string; name: string; appId?: string; organization?: string }[];
}

/** The dry run of an application CSV sync. */
export interface ApplicationImportPlan {
  toCreate: number;
  toUpdate: number;
  skipped: number;
  errors: { line: number; identifier?: string; message: string }[];
  decommissions: ApplicationImportDecommission[];
  /** Handed back to the import so it can tell the plan changed since the preview. */
  fingerprint: string;
  /** An explanation to show above the status changes. */
  note?: string | null;
  /** Set when the sync cannot go ahead as is. */
  refusal?: ApplicationImportRefusal | null;
}

/** One row of an assessment CSV import dry run. */
export interface AssessmentImportPreviewRow {
  line: number;
  name: string;
  application?: string;
  newApplication: boolean;
  assessmentType?: string;
  startDate?: string;
  endDate?: string;
  assessors: string[];
  campaign?: string;
  newCampaign: boolean;
  team?: string;
  errors: string[];
}

export interface AssessmentImportPreview {
  rows: AssessmentImportPreviewRow[];
  total: number;
  validCount: number;
  errorCount: number;
  newApplicationCount: number;
  newCampaignCount: number;
  /** True only when every row is valid; the import refuses otherwise. */
  valid: boolean;
}

export interface AssessmentImportResult {
  created: number;
  createdApplications: string[];
  createdCampaigns: string[];
  assessmentIds: string[];
}

// Application Types
export type ApplicationStatus = 'PRODUCTION' | 'DEVELOPMENT' | 'STAGING' | 'TESTING' | 'DECOMMISSIONED' | 'PLANNED';

export type ConnectionType = 'DEPENDS_ON' | 'USES_API' | 'CONSUMES_DATA' | 'AUTHENTICATES_WITH' | 'SHARES_INFRASTRUCTURE' | 'INTEGRATES_WITH';

export interface ApplicationUrl {
  url: string;
  title?: string | null;
  /** Exactly one entry of a non-empty list is primary. */
  primary?: boolean;
}

export interface Stakeholder {
  name: string;
  email: string;
  role: string;
}

export interface AppOwner {
  fullName: string;
  email: string;
}

export interface ApplicationComment {
  id: string;
  authorId: string;
  authorName: string;
  content: string;
  createdAt: string;
  updatedAt: string;
  systemGenerated?: boolean;
}

export interface Application {
  /** Usernames following the discussion; everyone here is notified on a new comment. */
  subscribers?: string[];
  id: string;
  appId?: string;
  name: string;
  description?: string;
  urls?: ApplicationUrl[];
  stakeHolders?: Stakeholder[];
  technologies?: string[];
  appOwner?: AppOwner;
  /** Internal user owning remediation; new assessments copy it onto their remediation manager. */
  remediationOwnerId?: string;
  remediationOwnerName?: string;
  status?: ApplicationStatus;
  organizationId?: string;
  /** Optional division within the organization; attribution only. */
  subOrganizationId?: string;
  region?: string;
  applicationType?: string;
  assessmentFrequency?: string;
  customFrequencyMonths?: number;
  lastAssessmentDate?: string;
  ownerName?: string;
  ownerEmail?: string;
  fieldDefinitions?: UserDefinedField[];
  fieldValues?: Record<string, string>;
  assignedUsers?: AssignedUser[];
  comments?: ApplicationComment[];
  createdBy?: string;
  lastUpdatedBy?: string;
  createdAt: string;
  updatedAt: string;
  openIssueCount?: number;
}

/** Pre-aggregated, SLA-aware vulnerability counts for the Vulnerability Trend panel. */
export interface VulnerabilityTrendSummary {
  allFindings: Record<string, number>;
  trackedOpen: Record<string, number>;
  pastDue: Record<string, number>;
  openOnTime: Record<string, number>;
  closed12mo: Record<string, number>;
  /** Opened, not closed, status ≠ 'Exception' (not SLA-gated) — disjoint from `exceptions`, unless exceptions are tracked as open findings, in which case an excepted finding is counted in both. */
  openFindings: Record<string, number>;
  /** Opened, not closed, status = 'Exception'. */
  exceptions: Record<string, number>;
  /** Closed findings carrying both an opened and a closed date — the denominator for MTTR. */
  closedWithDates: Record<string, number>;
  /** Total of those findings' open-to-close durations, in days. Mean = total / count; combine
   *  severities by summing both sides, never by averaging per-severity means. */
  daysToCloseTotal: Record<string, number>;
}

export interface CreateApplicationRequest {
  name: string;
  appId?: string;
  description?: string;
  urls?: ApplicationUrl[];
  stakeHolders?: Stakeholder[];
  technologies?: string[];
  appOwner?: AppOwner;
  remediationOwnerId?: string;
  status?: ApplicationStatus;
  organizationId?: string;
  /** Optional division within the organization; attribution only. */
  subOrganizationId?: string;
  applicationType?: string;
  assessmentFrequency?: string;
  customFrequencyMonths?: number;
  lastAssessmentDate?: string;
  fieldValues?: Record<string, string>;
}

export interface UpdateApplicationRequest {
  name: string;
  appId?: string;
  description?: string;
  urls?: ApplicationUrl[];
  stakeHolders?: Stakeholder[];
  technologies?: string[];
  appOwner?: AppOwner;
  /** Omit to keep, empty string to clear. */
  remediationOwnerId?: string;
  status?: ApplicationStatus;
  organizationId?: string;
  /** Optional division within the organization; attribution only. */
  subOrganizationId?: string;
  region?: string;
  applicationType?: string;
  assessmentFrequency?: string;
  customFrequencyMonths?: number;
  lastAssessmentDate?: string;
  fieldValues?: Record<string, string>;
}

// Application Connection Types
export interface ApplicationConnection {
  id: string;
  sourceApplicationId: string;
  sourceApplicationName?: string;
  targetApplicationId: string;
  targetApplicationName?: string;
  type: ConnectionType;
  description?: string;
  critical?: boolean;
  dataSensitivity?: string;
  createdBy?: string;
  lastUpdatedBy?: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateApplicationConnectionRequest {
  sourceApplicationId: string;
  targetApplicationId: string;
  type: ConnectionType;
  description?: string;
  critical?: boolean;
  dataSensitivity?: string;
}

export interface UpdateApplicationConnectionRequest {
  type: ConnectionType;
  description?: string;
  critical?: boolean;
  dataSensitivity?: string;
}

// Report Template & Assessment Types
export type FieldType = 'STRING' | 'RICH_TEXT' | 'DROPDOWN' | 'HYPERLINK';
export type FieldScope = 'ASSESSMENT' | 'VULNERABILITY' | 'APPLICATION' | 'ORGANIZATION';

export interface UserDefinedField {
  id: string;
  variableName: string;
  displayName: string;
  helpText?: string;
  fieldType: FieldType;
  dropdownOptions?: string[];
  defaultValue?: string;
  required?: boolean;
  maxLength?: number;
  minLength?: number;
  displayOrder?: number;
  fieldScope?: FieldScope;
  /** Offered on the scheduling form. Off unless ticked in the Report Designer. */
  showInScheduling?: boolean;
}

/** Font colour and cell fill for one value of one colourable dimension, as bare RRGGBB hex. */
export interface ColourPair {
  text?: string;
  fill?: string;
}

/** One user-defined field's allocated colour slot and the colours for its values. */
export interface FieldColours {
  slot?: number;
  values: Record<string, ColourPair>;
}

/**
 * What each painted colour sentinel in a DOCX template resolves to.
 *
 * Severity is keyed on the enum name (CRITICAL, HIGH, …) so renaming a severity in Organization
 * Config cannot break it. Likelihood and impact are free-text on the vulnerability — they happen to
 * use the same five levels, via SeverityLevelSelect — so they are keyed on the stored value and
 * matched case-insensitively by the backend.
 */
export interface ReportPalette {
  severity: Record<string, ColourPair>;
  likelihood: Record<string, ColourPair>;
  impact: Record<string, ColourPair>;
  customFields: Record<string, FieldColours>;
  /**
   * Whether likelihood and impact carry their own colours rather than severity's. Off by default:
   * all three are the same five levels, so the designer shows one setting until this is set.
   */
  separateRatingColours?: boolean;
  nextCustomSlot?: number;
}

export interface ReportTemplate {
  id: string;
  name: string;
  description?: string;
  assessmentTypeId: string;
  css?: string;
  font?: string;
  reportPalette?: ReportPalette;
  templateFileId?: string;
  templateFileName?: string;
  templateFileSize?: number;
  templateFileContentType?: string;
  retestTemplateFileId?: string;
  retestTemplateFileName?: string;
  retestTemplateFileSize?: number;
  retestTemplateFileContentType?: string;
  version: number;
  scoringType?: ScoringType;
  sections: string[];
  userDefinedFields: UserDefinedField[];
  active: boolean;
  createdBy?: string;
  lastUpdatedBy?: string;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string;
}

export interface ReportTemplateSummary {
  id: string;
  name: string;
  description?: string;
  assessmentTypeId: string;
  templateFileName?: string;
  templateFileSize?: number;
  version: number;
  fieldCount: number;
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateReportTemplateRequest {
  name: string;
  description?: string;
  assessmentTypeId: string;
  css?: string;
  scoringType?: ScoringType;
  sections?: string[];
  userDefinedFields: UserDefinedField[];
}

export interface UpdateReportTemplateRequest {
  name?: string;
  description?: string;
  assessmentTypeId?: string;
  css?: string;
  font?: string;
  /** Omitted when the edit was not about colours; the backend then leaves the palette alone. */
  reportPalette?: ReportPalette;
  scoringType?: ScoringType;
  sections?: string[];
  userDefinedFields?: UserDefinedField[];
  active?: boolean;
}

export interface VulnerabilitySla {
  severity: string;
  pastDueDays: number;
  warningDays: number;
}

/**
 * One remediation stage a fix moves through (e.g. Development → Staging → Production).
 * Ordered; the last configured stage is terminal — completing it closes the vulnerability.
 * The id is stable across renames (completions are keyed by it).
 */
export interface RemediationStage {
  id: string;
  name: string;
}

/** One row of a vulnerability's composed stage view (every configured stage, in order). */
export interface VulnerabilityStageCompletion {
  stageId: string;
  stageName: string;
  terminal: boolean;
  completedAt?: string;
  completedBy?: string;
}

export interface AssessmentWorkflowConfig {
  id?: string;
  statuses: string[];
  newAssessmentStatus: string;
  inProgressStatus: string;
  completedStatus: string;
  statusColors?: Record<string, string>;
  vulnerabilitySlas?: VulnerabilitySla[];
  vulnerabilityStatuses?: string[];
  /** Ordered remediation stages; the last one is terminal (closes the vulnerability). */
  remediationStages?: RemediationStage[];
  allowSelfPeerReview?: boolean;
  allowRetestEvidenceEditAfterReport?: boolean;
}

/** One assessment workflow: its statuses, SLAs, vulnerability statuses and remediation stages. */
export interface Workflow {
  id: string;
  name: string;
  /** Default Workflow (id `default`): it can't be archived or deleted. */
  defaultWorkflow: boolean;
  /** Hidden from pickers; its assessments keep working. */
  archived: boolean;
  statuses: string[];
  newAssessmentStatus: string;
  inProgressStatus: string;
  completedStatus: string;
  statusColors: Record<string, string> | null;
  vulnerabilitySlas: VulnerabilitySla[] | null;
  /** This workflow's own vulnerability statuses; the built-in ones are listed separately. */
  vulnerabilityStatuses: string[] | null;
  builtInVulnerabilityStatuses: string[];
  remediationStages: RemediationStage[];
  allowSelfPeerReview: boolean;
  allowRetestEvidenceEditAfterReport: boolean;
  createdAt: string;
  updatedAt: string;
  /** Vulnerability status renames still updating findings in the background. */
  renamesInProgress: WorkflowRenameInProgress[];
}

export interface WorkflowRenameInProgress {
  fromName: string;
  toName: string;
  /** Findings updated so far. */
  processed: number;
}

/** How many assessment types and assessments use a workflow. */
export interface WorkflowUsage {
  workflowId: string;
  assessmentTypeCount: number;
  assessmentCount: number;
}

/** A status row in a workflow edit: its name when the editor loaded (null for a new row) and its name now. */
export interface WorkflowNamedEntry {
  originalName: string | null;
  name: string;
}

export interface CreateWorkflowRequest {
  /** The workflow whose settings the new one copies. */
  sourceWorkflowId: string;
  name: string;
}

export interface UpdateWorkflowRequest {
  name: string;
  statuses: WorkflowNamedEntry[];
  newAssessmentStatus: string;
  inProgressStatus: string;
  completedStatus: string;
  /** Keyed by the statuses' new names. */
  statusColors: Record<string, string>;
  vulnerabilitySlas: VulnerabilitySla[];
  vulnerabilityStatuses: WorkflowNamedEntry[];
  remediationStages: RemediationStage[];
  allowSelfPeerReview: boolean;
  allowRetestEvidenceEditAfterReport: boolean;
}

/** One reason the server refused a workflow change (the `violations` of a 409). */
export interface WorkflowViolation {
  kind:
    | 'ASSESSMENT_STATUS_IN_USE'
    | 'VULNERABILITY_STATUS_IN_USE'
    | 'REMEDIATION_STAGE_IN_USE'
    | 'RENAME_IN_PROGRESS'
    | 'NAME_TAKEN'
    | 'DEFAULT_WORKFLOW'
    | 'USED_BY_ASSESSMENT_TYPES'
    | 'USED_BY_ASSESSMENTS'
    | 'TARGET_ARCHIVED';
  name: string;
  /** How many things use it; 0 when the kind is not a count. */
  count: number;
}

/** What moving an assessment to another workflow changes; `applied` is false for a dry run. */
export interface WorkflowMovePreview {
  assessmentId: string;
  fromWorkflowId: string;
  toWorkflowId: string;
  fromStatus: string;
  toStatus: string;
  findingCount: number;
  findingStatusChanges: { from: string; to: string; count: number }[];
  /** Findings whose stored due or warning date changes under the target's SLAs. */
  dueDateChanges: number;
  remappedStageCompletions: number;
  /** Completions whose stage has no same-named stage on the target: kept, but not shown. */
  unmappedStageCompletions: number;
  applied: boolean;
}

export type AssessmentPeerReviewStatus = 'IN_PROGRESS' | 'IN_PEER_REVIEW' | 'NEEDS_ACCEPTANCE' | 'COMPLETE';

export type PeerReviewStatus = 'PENDING' | 'IN_REVIEW' | 'COMPLETED';

export interface PeerReviewVulnerability {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  displayId?: string | null;
  vulnerabilityId: string;
  name: string;
  severity: VulnerabilitySeverity;
  order: number;
  likelihood?: string;
  impact?: string;
  cvssScore?: number;
  cvssString?: string;
  // Snapshot
  description?: string;
  recommendation?: string;
  details?: string;
  fieldValues?: Record<string, string>;
  // Reviewer edits
  revisedDescription?: string;
  revisedRecommendation?: string;
  revisedDetails?: string;
  revisedFieldValues?: Record<string, string>;
  // Reviewer notes
  descriptionNotes?: string;
  recommendationNotes?: string;
  detailsNotes?: string;
  fieldNotes?: Record<string, string>;
}

// Reserved fieldNotes key for the section-level reviewer note covering all
// string/dropdown assessment variables (they share one note, not one each).
export const ASSESSMENT_VARIABLES_NOTES_KEY = '__assessment_variables__';

export interface PeerReview {
  id: string;
  assessmentId: string;
  assessmentName?: string;
  snapshotFieldValues: Record<string, string>;
  revisedFieldValues: Record<string, string>;
  fieldNotes: Record<string, string>;
  vulnerabilities: PeerReviewVulnerability[];
  submittedByUserId?: string;
  submittedByName?: string;
  reviewedByUserId?: string;
  reviewedByName?: string;
  /** Everyone who has worked this review, and their names in the same order. */
  reviewerUserIds?: string[];
  reviewerNames?: string[];
  status: PeerReviewStatus;
  createdAt: string;
  completedAt?: string;
}

export interface UpdatePeerReviewRequest {
  revisedFieldValues?: Record<string, string>;
  fieldNotes?: Record<string, string>;
  vulnerabilities?: PeerReviewVulnerability[];
}

export interface AcceptPeerReviewRequest {
  acceptedAssessmentFieldIds: string[];
  acceptedVulnerabilityChanges: Record<string, string[]>;
}

export interface EngagementUrl {
  url: string;
  description: string;
}

export interface Stakeholder {
  name: string;
  email: string;
  role: string;
}

export interface AssessmentFile {
  id: string;
  fileName: string;
  contentType: string;
  fileSize: number;
  uploadedBy: string;
  uploadedByName: string;
  uploadedAt: string;
  downloadUrl?: string; // populated on demand
}

export interface VulnerabilitySummary {
  critical: number;
  high: number;
  medium: number;
  low: number;
  informational: number;
  /** Findings not filed under any of the assessment's report sections; 0 when it has none. */
  unsectioned?: number;
}

export type UnavailabilityKind = 'TIME_OFF' | 'HOLIDAY' | 'BLOCK';

export interface Unavailability {
  userId: string;
  start: string;
  end: string;
  kind: UnavailabilityKind;
  label: string;
  sourceId?: string;
}

export interface HolidayEntry {
  date: string;
  key?: string | null;
  name: string;
  added: boolean;
}

export interface HolidayRegion {
  code: string;
  name: string;
  subdivisions: HolidayRegion[];
}

export interface TimeOffEntry {
  id: string;
  userId: string;
  startDate: string;
  endDate: string;
  note?: string | null;
}

export interface UserAvailability {
  userId: string;
  holidayRegion?: string | null;
  effectiveRegion?: string | null;
  defaultRegion?: string | null;
  upcomingHolidays: HolidayEntry[];
  timeOff: TimeOffEntry[];
}

export type ScheduleBlockScope = 'EVERYONE' | 'TEAM' | 'USERS';

export interface ScheduleBlock {
  id: string;
  title: string;
  note?: string | null;
  startDate: string;
  endDate: string;
  scope: ScheduleBlockScope;
  teamId?: string | null;
  teamName?: string | null;
  userIds: string[];
  createdBy?: string;
}

export interface ScheduleBlockRequest {
  title: string;
  note?: string;
  startDate: string;
  endDate: string;
  scope: ScheduleBlockScope;
  teamId?: string;
  userIds?: string[];
}

export interface HolidayOverrideEntry {
  id: string;
  date: string;
  endDate: string;
  name: string;
}

export interface RegionHolidays {
  region: string;
  year: number;
  library: HolidayEntry[];
  disabledKeys: string[];
  added: HolidayOverrideEntry[];
  /** Off on the region's country (a subdivision inherits them); toggled only at the country level. */
  inheritedDisabledKeys?: string[];
}

/** Custom field values recorded on one user, keyed by field id. */
export interface UserFieldValues {
  userId: string;
  values: Record<string, string>;
}

export interface UserFieldValuesSectionProps {
  userId: string;
}

/** Lets the Users form save the section's values as part of its own submit. */
export interface UserFieldValuesSectionHandle {
  save(): Promise<void>;
}

/** Props for the overlay's availability card; `userId` set means a manager editing someone else. */
export interface AvailabilityProfileCardProps {
  userId?: string;
}

/**
 * Whether one candidate assessor is already booked across a proposed assessment window.
 * Asked about everyone who could be assigned, so the picker can show availability before
 * a choice is made rather than warning about it afterwards.
 */
export interface AssessorAvailability {
  userId: string;
  busy: boolean;
  conflicts: {
    id: string;
    name: string;
    startDate: string;
    plannedEndDate: string;
  }[];
  unavailable: Unavailability[];
}

export interface Assessment {
  id: string;
  name: string;
  applicationId: string;
  appId?: string; // Human-readable application id, for display
  applicationName?: string; // For display in tables
  assessmentTypeId: string;
  assessmentTypeName?: string; // For display in tables
  /** The workflow this assessment runs on: its type's workflow when created, unless it has been moved. */
  workflowId?: string;
  /** Computed by the server from this assessment's own workflow — never compare status text to decide this. */
  completed: boolean;
  organizationId: string;
  campaignId?: string;
  campaignName?: string; // For display in tables
  teamId?: string;
  teamName?: string; // For display in tables
  reportTemplateId: string;
  reportTemplateVersion: number;
  templateName: string;
  templateCss?: string;
  templateFileId?: string;
  scoringType?: ScoringType;
  sections?: string[];
  fieldDefinitions: UserDefinedField[];
  fieldValues: Record<string, string>;
  status: string;
  peerReviewStatus?: AssessmentPeerReviewStatus;
  activePeerReviewId?: string;
  assessorId?: string; // Legacy field
  assessorIds?: string[];
  assessorNames?: string[]; // For display in tables
  assessorEmails?: string[];
  engagementManagerId?: string;
  engagementManagerName?: string;
  engagementManagerEmail?: string;
  remediationManagerId?: string;
  assessmentDate?: string; // Legacy field
  startDate?: string;
  plannedEndDate?: string;
  peerReviewedAt?: string;
  completedDate?: string;
  scope?: string;
  engagementUrls?: EngagementUrl[];
  stakeholders?: Stakeholder[];
  isPastDue?: boolean; // Computed field
  /** Survey review state: WAITING (a request not yet confirmed by the owners), CONFIRMED, or null (none). */
  surveyStatus?: 'WAITING' | 'CONFIRMED' | null;
  surveyRequestCount?: number;
  /** Requests not yet confirmed. */
  surveyWaitingCount?: number;
  attachments?: AssessmentFile[];
  vulnerabilitySummary?: VulnerabilitySummary; // Vulnerability counts
  generatedReportFileId?: string;
  reportGeneratedAt?: string;
  createdBy?: string;
  lastUpdatedBy?: string;
  createdAt: string;
  updatedAt: string;
  deletedAt?: string;
}

export interface CreateAssessmentRequest {
  name: string;
  applicationId?: string;
  appId?: string;
  applicationName?: string;
  assessmentTypeId: string;
  campaignId?: string;
  reportTemplateId: string;
  teamId?: string;
  assessorId?: string; // Legacy field
  assessorIds?: string[];
  engagementManagerId?: string;
  remediationManagerId?: string;
  startDate?: string;
  plannedEndDate?: string;
  scope?: string;
  engagementUrls?: EngagementUrl[];
  stakeholders?: Stakeholder[];
  initialFieldValues?: Record<string, string>;
}

/**
 * Values an outside source hands the scheduling form, named the way people name things rather
 * than by id. The form resolves each one against its own lists and reports what it couldn't place.
 */
export interface AssessmentPrefill {
  /** Selects the application with this Application Id if one exists, else starts a new one. */
  appId?: string;
  applicationName?: string;
  assessmentName?: string;
  /** yyyy-mm-dd */
  startDate?: string;
  /** A planned-end duration preset, in working days (e.g. '3'). */
  duration?: string;
  assessorEmails?: string[];
  /** A workflow status, matched ignoring spaces and case. */
  status?: string;
  /** An assessment type, matched by name against the form's list, ignoring case. */
  assessmentTypeName?: string;
  teamName?: string;
  /** Variable values keyed by the field's display name. */
  variables?: Record<string, string>;
}

/** The slot on the scheduling form an edition can fill with a way to pre-fill it. */
export interface AssessmentPrefillActionProps {
  /** Applies the values. The form itself tells the user about anything it couldn't place. */
  onPrefill: (prefill: AssessmentPrefill) => Promise<void>;
}

/** The By User timeline's range. */
export type TimelineSpan = 'week' | 'month' | 'quarter';

/**
 * The Engagements "By User" timeline slot, filled by the paid overlay (feature
 * `team_scheduling`). Core owns the data — assessments, the user directory, the fetched
 * window — and the persisted filter state; the overlay owns the drawing.
 */
export interface AssessorTimelineProps {
  assessments: Assessment[];
  workflows?: Workflow[];
  /**
   * The user directory, so people with nothing booked still get a row. `null` when the viewer
   * can't read users: rows then come only from the assessors on the loaded assessments.
   */
  users: User[] | null;
  /** Teams for the filter; empty hides it (the teams list needs the same permission as users). */
  teams: Team[];
  teamId: string;
  onTeamChange: (teamId: string) => void;
  /**
   * Hide every user who has no assessment assigned to them in the visible range, regardless of
   * status — a completed assessment still counts as "booked." Off shows every internal user
   * whether or not they have anything assigned. Assessment bars themselves are never filtered
   * by status; this only controls which user rows appear.
   */
  activeOnly: boolean;
  onActiveOnlyChange: (activeOnly: boolean) => void;
  span: TimelineSpan;
  onSpanChange: (span: TimelineSpan) => void;
  onEventClick?: (assessment: Assessment) => void;
  /** Called with the visible [start, end] dates (inclusive, YYYY-MM-DD) so the parent can fetch them. */
  onRangeChange?: (start: string, end: string) => void;
  loading?: boolean;
  unavailability?: Unavailability[];
}

/** A person who can be assigned to an assessment (the assessor picker's option shape). */
export interface AssignableUser {
  id: string;
  displayName: string;
  email?: string;
}

export interface UpdateAssessmentRequest {
  name?: string;
  applicationId?: string;
  assessmentTypeId?: string;
  campaignId?: string;
  reportTemplateId?: string;
  teamId?: string;
  fieldValues?: Record<string, string>;
  status?: string;
  assessorId?: string; // Legacy field
  assessorIds?: string[];
  engagementManagerId?: string;
  remediationManagerId?: string;
  startDate?: string;
  /**
   * When the assessment was completed. Supplied at the completion transition by importers; on an
   * already-completed assessment only a super admin may change it.
   */
  completedDate?: string;
  plannedEndDate?: string;
  scope?: string;
  engagementUrls?: EngagementUrl[];
  stakeholders?: Stakeholder[];
  /** With a type change, also move the assessment to the new type's workflow. Needs config:write. */
  moveToTypeWorkflow?: boolean;
}

export interface ManagerDashboardPeriodCounts {
  week: number;
  month: number;
  year: number;
  allTime: number;
}

export interface ManagerDashboardSummary {
  completedAssessments: ManagerDashboardPeriodCounts;
  vulnerabilities: ManagerDashboardPeriodCounts;
}

export interface ManagerDashboardAssessorCompletedCount {
  assessorId: string;
  assessorName: string;
  count: number;
}

export interface ManagerDashboardStats {
  severityBreakdown: Record<string, number>;
  statusBreakdown: Record<string, number>;
  completedByAssessor: ManagerDashboardAssessorCompletedCount[];
  totalVulnerabilities: number;
  totalAssessments: number;
  totalCompletedAssessments: number;
}

export interface ManagerDashboardAssessment {
  assessment: Assessment;
  teamNames: string[];
}

export interface ManagerDashboardVulnerability {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  displayId?: string | null;
  id: string;
  name: string;
  severity: VulnerabilitySeverity;
  cvssScore?: number;
  categoryName?: string;
  openedAt?: string;
  closedAt?: string;
  status?: string;
  trackingId?: string;
  assessmentId: string;
  assessmentName?: string;
  appId?: string;
  applicationName?: string;
}

export interface ManagerDashboardVulnerabilityDetail {
  vulnerability: Vulnerability;
  assessment: Assessment;
}

export interface ManagerDashboardFilters {
  search?: string;
  applicationId?: string;
  assessmentTypeId?: string;
  assessorId?: string;
  status?: string;
  teamId?: string;
  campaignId?: string;
  severities?: string[];
  startDateFrom?: string;
  startDateTo?: string;
  endDateFrom?: string;
  endDateTo?: string;
  showCompleted?: boolean;
}

export interface AssessmentMetrics {
  totalCount: number;
  pastDueCount: number;
  statusCounts?: Record<string, number>;
  /** Assessments with at least one unconfirmed survey request. */
  surveyWaitingCount?: number;
  /** Assessments with survey requests, all confirmed. */
  surveyConfirmedCount?: number;
}

export interface ConflictCheckRequest {
  assessmentId?: string | null;
  assessorIds: string[];
  startDate: string;
  endDate: string;
}

export interface FieldLockInfo {
  fieldId: string;
  username: string;
  displayName: string;
}

export interface VulnerabilityCategory {
  id: string;
  name: string;
  description?: string;
  createdBy: string;
  lastUpdatedBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateVulnerabilityCategoryRequest {
  name: string;
  description?: string;
}

export interface UpdateVulnerabilityCategoryRequest {
  name?: string;
  description?: string;
}

export type VulnerabilitySeverity = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW' | 'INFORMATIONAL';

export type ScoringType = 'NATIVE' | 'CVSS_31' | 'CVSS_40';

export interface DefaultVulnerability {
  id: string;
  name: string;
  severity: VulnerabilitySeverity;
  likelihood?: string;
  impact?: string;
  cvssScore31?: number;
  cvssString31?: string;
  cvssScore40?: number;
  cvssString40?: string;
  description?: string;
  recommendation?: string;
  order: number;
  vulnerabilityCategoryId?: string;
  vulnerabilityCategory?: VulnerabilityCategory;
  fieldValues?: Record<string, string>;
  archived: boolean;
  createdBy: string;
  lastUpdatedBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateDefaultVulnerabilityRequest {
  name: string;
  severity: VulnerabilitySeverity;
  likelihood?: string;
  impact?: string;
  cvssScore31?: number;
  cvssString31?: string;
  cvssScore40?: number;
  cvssString40?: string;
  description?: string;
  recommendation?: string;
  vulnerabilityCategoryId?: string;
  fieldValues?: Record<string, string>;
  order?: number;
}

export interface UpdateDefaultVulnerabilityRequest {
  name?: string;
  severity?: VulnerabilitySeverity;
  likelihood?: string;
  impact?: string;
  cvssScore31?: number;
  cvssString31?: string;
  cvssScore40?: number;
  cvssString40?: string;
  description?: string;
  recommendation?: string;
  vulnerabilityCategoryId?: string;
  fieldValues?: Record<string, string>;
  order?: number;
}

export interface DefaultVulnerabilityImportResult {
  importedCount: number;
  skippedCount: number;
  categoriesCreatedCount: number;
  errors: string[];
}

export interface VulnerabilityComment {
  id: string;
  authorId: string;
  authorName: string;
  content: string;
  createdAt: string;
  updatedAt: string;
  systemGenerated?: boolean;
}

/**
 * Who a finding belongs to and who to talk to about it. Resolved server-side on a single
 * vulnerability read — the detail panel opens from the global list, where no application or
 * organization has been loaded.
 */
/** One kind of record in a global search answer. */
export type GlobalSearchGroupType = 'vulnerabilities' | 'assessments' | 'applications' | 'users' | 'assessmentTypes' | 'surveys';

export interface GlobalSearchItem {
  id: string;
  title: string;
  subtitle?: string;
  /** Severity, status, or the record's own id. */
  badge?: string;
  /** A vulnerability's assessment. */
  assessmentId?: string;
}

export interface GlobalSearchGroup {
  type: GlobalSearchGroupType;
  /** Everything that matched; more than `items` holds when the group was cut short. */
  total: number;
  items: GlobalSearchItem[];
}

export interface GlobalSearchResult {
  query: string;
  groups: GlobalSearchGroup[];
}

export interface VulnerabilityContext {
  applicationId?: string;
  /** Human-readable application id (e.g. APP-0042), not the primary key. */
  appId?: string;
  applicationName?: string;
  organizationId?: string;
  organizationName?: string;
  subOrganizationId?: string;
  subOrganizationName?: string;
  appOwnerName?: string;
  appOwnerEmail?: string;
  /** Assessment stakeholders followed by the application's, deduplicated by email. */
  stakeholders?: Stakeholder[];
}

export interface Vulnerability {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  displayId?: string | null;
  /**
   * The finding this one was carried forward from, when it was added from another assessment's
   * history. Null for a finding raised in place.
   */
  carriedForwardFromId?: string;
  /** Usernames following the discussion; everyone here is notified on a new comment. */
  subscribers?: string[];
  id: string;
  name: string;
  severity: VulnerabilitySeverity;
  section?: string;
  likelihood?: string;
  impact?: string;
  cvssScore?: number;
  cvssString?: string;
  assetLocation?: string;
  description?: string;
  recommendation?: string;
  details?: string;
  trackingId?: string;
  order: number;
  status?: string;
  openedAt?: string;
  closedAt?: string;
  /** User id of the person accountable for the fix; only internal users may change it. */
  remediationOwnerId?: string;
  /** Display name for remediationOwnerId, resolved server-side. */
  remediationOwnerName?: string;
  /** Planned remediation date as a calendar date (`YYYY-MM-DDT00:00:00`); null when none is planned. */
  plannedRemediationDate?: string | null;
  /** Free-text plan for getting the finding fixed. */
  remediationPlan?: string | null;
  /** Application / organization / owner / stakeholder context; single-vulnerability reads only. */
  context?: VulnerabilityContext;
  fieldDefinitions: UserDefinedField[];
  fieldValues: Record<string, string>;
  comments?: VulnerabilityComment[];
  exceptionNumber?: string;
  exceptionStartDate?: string;
  exceptionApproval?: string;
  exceptionState?: string;
  exceptionExpiryDate?: string;
  exceptionJustification?: string;
  exceptionFiles?: AssessmentFile[];
  assessmentId: string;
  vulnerabilityCategoryId?: string;
  vulnerabilityCategory?: VulnerabilityCategory;
  createdBy: string;
  lastUpdatedBy: string;
  createdAt: string;
  updatedAt: string;
}

/** A row of the global vulnerabilities list (GET /vulnerabilities) — a subset of the vuln fields
 *  plus the joined application/assessment/organization display names, enriched server-side. */
export interface VulnerabilityListItem {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  displayId?: string | null;
  id: string;
  name: string;
  severity: VulnerabilitySeverity;
  status?: string;
  assetLocation?: string;
  cvssScore?: number;
  openedAt?: string;
  closedAt?: string;
  /** When the vulnerability was last changed. */
  updatedAt?: string;
  plannedRemediationDate?: string | null;
  /** Server-computed: `planned` (on track), `past` (date passed), or null (no date, or closed). */
  plannedRemediationState?: 'planned' | 'past' | null;
  exceptionNumber?: string;
  exceptionState?: string;
  exceptionApproval?: string;
  assessmentId: string;
  /** The workflow the finding's assessment runs on; findings have no workflow of their own. */
  workflowId?: string;
  applicationId?: string;
  organizationId?: string;
  assessmentName?: string;
  applicationName?: string;
  organizationName?: string;
  /** Remediation stage completions: stage id → completedAt. The terminal stage is `closedAt`. */
  stageCompletions?: Record<string, string>;
}

export interface CreateVulnerabilityRequest {
  name: string;
  severity: VulnerabilitySeverity;
  likelihood?: string;
  impact?: string;
  cvssScore?: number;
  cvssString?: string;
  assetLocation?: string;
  description?: string;
  recommendation?: string;
  details?: string;
  vulnerabilityCategoryId?: string;
  fieldValues?: Record<string, string>;
  section?: string;
}

export interface UpdateVulnerabilityRequest {
  name?: string;
  severity?: VulnerabilitySeverity;
  likelihood?: string;
  impact?: string;
  cvssScore?: number;
  cvssString?: string;
  assetLocation?: string;
  trackingId?: string;
  description?: string;
  recommendation?: string;
  details?: string;
  vulnerabilityCategoryId?: string;
  fieldValues?: Record<string, string>;
  openedAt?: string;
  section?: string;
}

/** Body of PATCH .../vulnerabilities/{id}/remediation-plan; only the fields given change. */
export interface UpdateRemediationPlanRequest {
  /** A calendar date sent as `YYYY-MM-DDT00:00:00`. */
  plannedRemediationDate?: string;
  /** Removes the planned date. */
  clearPlannedRemediationDate?: boolean;
  /** Absent leaves the plan unchanged; an empty string clears it (max 10,000 characters). */
  remediationPlan?: string;
}

export interface UpdateVulnerabilityExceptionRequest {
  exceptionNumber?: string;
  exceptionStartDate?: string;
  exceptionApproval?: string;
  exceptionState?: string;
  exceptionExpiryDate?: string;
  exceptionJustification?: string;
}

// Checklist Types
export interface ChecklistTemplateQuestion {
  id: string;
  text: string;
  order: number;
}

export interface ChecklistTemplate {
  id: string;
  name: string;
  assessmentTypeId: string;
  questions: ChecklistTemplateQuestion[];
  active: boolean;
  preventClosure: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateChecklistTemplateRequest {
  name: string;
  assessmentTypeId: string;
  questions: ChecklistTemplateQuestion[];
  preventClosure: boolean;
}

export interface UpdateChecklistTemplateRequest {
  name?: string;
  assessmentTypeId?: string;
  questions?: ChecklistTemplateQuestion[];
  active?: boolean;
  preventClosure?: boolean;
}

export type ChecklistResult = 'PASS' | 'FAIL' | 'NA';

export interface ChecklistResponse {
  questionId: string;
  questionText: string;
  result: ChecklistResult | null;
  comment: string;
  order: number;
}

export interface AssessmentChecklist {
  id: string;
  assessmentId: string;
  templateId: string;
  templateName: string;
  responses: ChecklistResponse[];
  createdAt: string;
  updatedAt: string;
}

export interface AddAssessmentChecklistRequest {
  templateId: string;
}

export interface UpdateAssessmentChecklistRequest {
  responses: ChecklistResponse[];
}

// Survey Types
export type SurveyFieldType = 'TEXTAREA' | 'DROPDOWN' | 'YES_NO';
export type SurveyStatus = 'INCOMPLETE' | 'COMPLETE';

export interface SurveyTemplateQuestion {
  id: string;
  text: string;
  fieldType: SurveyFieldType;
  dropdownOptions?: string[];
  order: number;
}

export interface SurveyTemplate {
  id: string;
  name: string;
  questions: SurveyTemplateQuestion[];
  active: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateSurveyTemplateRequest {
  name: string;
  questions: SurveyTemplateQuestion[];
}

export interface UpdateSurveyTemplateRequest {
  name?: string;
  questions?: SurveyTemplateQuestion[];
  active?: boolean;
}

export interface SurveyResponse {
  questionId: string;
  questionText: string;
  fieldType: SurveyFieldType;
  dropdownOptions?: string[];
  answer: string | null;
  /** The answer when the survey was last reopened; null when blank or never reopened. */
  previousAnswer: string | null;
  /** True when the answer differs from previousAnswer since a reopen. */
  changed: boolean;
  order: number;
}

/** An application's living survey (one per application + template). `responses` is null in list views. */
export interface ApplicationSurvey {
  id: string;
  applicationId: string;
  templateId: string;
  templateName: string;
  templateActive: boolean;
  status: SurveyStatus;
  responses: SurveyResponse[] | null;
  changedCount: number;
  completedBy: string | null;
  completedAt: string | null;
  reopenedAt: string | null;
  lastRequestedAssessmentId: string | null;
  lastRequestedAssessmentName: string | null;
  requests: AssessmentSurveyRequest[];
  canEdit: boolean;
  createdAt: string;
  updatedAt: string;
}

/** An assessment's request on an application survey, joined to the survey's current state. */
export interface AssessmentSurveyRequest {
  id: string;
  assessmentId: string;
  assessmentName: string;
  applicationId: string;
  applicationSurveyId: string;
  templateId: string;
  templateName: string;
  surveyStatus: SurveyStatus;
  changedCount: number;
  requestedBy: string | null;
  requestedAt: string;
  confirmedBy: string | null;
  confirmedAt: string | null;
}

export interface AddAssessmentSurveyRequest {
  templateId: string;
}

export interface UpdateApplicationSurveyRequest {
  responses?: SurveyResponse[];
  complete?: boolean;
}

export interface SsoSaml2Config {
  enabled: boolean;
  idpMetadataUrl?: string;
  spEntityId?: string;
  privateKeyPem?: string; // "••••••••" if set, null if not
  certificatePem?: string;
  emailAttribute?: string;
  buttonLabel?: string;
  birthrightAccess?: boolean;
  allowIdpInitiated?: boolean;
  acsUrl?: string; // read-only, computed by the backend
  // Microsoft Graph user lookup (typeahead) credentials
  graphTenantId?: string;
  graphClientId?: string;
  graphClientSecret?: string; // "••••••••" if set, null if not
}

export interface AzureDirectoryUser {
  displayName?: string;
  email?: string;
  firstName?: string;
  lastName?: string;
}

export interface SsoOidcConfig {
  enabled: boolean;
  clientId?: string;
  clientSecret?: string; // "••••••••" if set, null if not
  issuerUri?: string;
  emailClaim?: string;
  buttonLabel?: string;
}

export interface SsoGithubConfig {
  enabled: boolean;
  clientId?: string;
  clientSecret?: string; // "••••••••" if set, null if not
  baseUrl?: string; // blank for github.com; a base URL for Enterprise Server
  buttonLabel?: string;
  allowedOrganizations?: string; // comma-separated org logins; blank = any account
  callbackUrl?: string; // read-only, derived
}

export interface SsoConfig {
  saml2: SsoSaml2Config;
  oidc: SsoOidcConfig;
  github: SsoGithubConfig;
}

export interface SsoStatus {
  saml2Enabled: boolean;
  saml2ButtonLabel: string;
  oidcEnabled: boolean;
  oidcButtonLabel: string;
  githubEnabled: boolean;
  githubButtonLabel: string;
}

// Notebook Types
export interface NotebookAttachment {
  id: string;
  fileName: string;
  contentType: string;
  fileSize: number;
  uploadedById: string;
  uploadedByName: string;
  uploadedAt: string;
  downloadUrl?: string;
}

export interface ModificationRecord {
  userId: string;
  userName: string;
  modifiedAt: string;
}

export interface NotebookNode {
  id: string;
  applicationId: string;
  assessmentId?: string;
  parentId?: string;
  title: string;
  content: string;
  orderIndex: number;
  depth: number;
  attachments: NotebookAttachment[];
  createdAt: string;
  createdById: string;
  createdByName: string;
  lastModifiedAt: string;
  modifiedBy: ModificationRecord[];
  children?: NotebookNode[];
  hasChildren: boolean;
}

export interface CreateNotebookNodeRequest {
  title: string;
  content?: string;
  parentId?: string;
  orderIndex?: number;
}

export interface UpdateNotebookNodeRequest {
  title?: string;
  content?: string;
  orderIndex?: number;
}

export interface MoveNotebookNodeRequest {
  newParentId?: string;
  newOrderIndex: number;
}

export interface NotebookSearchResult {
  node: NotebookNode;
  breadcrumb: string[];
  assessmentName?: string;
}

export type RetestStatus = 'REQUESTED' | 'SCHEDULED' | 'IN_PROGRESS' | 'PASSED' | 'FAILED' | 'CANCELLED';

export interface Retest {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  vulnerabilityDisplayId?: string | null;
  id: string;
  vulnerabilityId: string;
  vulnerabilityName?: string;
  vulnerabilitySeverity?: string;
  assessmentId: string;
  assessmentName?: string;
  applicationId?: string;
  applicationName?: string;
  /** The application's human-facing ID (e.g. APP-1234). */
  applicationAppId?: string;
  scheduledStartDate: string;
  scheduledEndDate: string;
  /** When it was verified complete; written only at completion. */
  closedDate?: string;
  /** Who verified it, stamped at completion (not the last editor). */
  completedBy?: string;
  completedByName?: string;
  assignedAssessorIds: string[];
  assignedAssessorNames?: string[];
  status: RetestStatus;
  result?: 'PASS' | 'FAIL';
  comment?: string;
  scope?: string;
  createdBy?: string;
  createdAt: string;
  updatedAt: string;
  evidence?: string;
  evidenceUpdatedAt?: string;
  evidenceLockedAt?: string;
  /** Whether evidence can still be edited (false once locked by the retest report / workflow setting). */
  evidenceEditable?: boolean;
  /** When the assessment's retest report was last generated; null/undefined if it never was. */
  assessmentRetestReportGeneratedAt?: string;
}

export interface CreateRetestRequest {
  vulnerabilityId: string;
  /** Omit both dates to create a retest REQUEST (app owners) that staff schedule later. */
  scheduledStartDate?: string;
  scheduledEndDate?: string;
  assignedAssessorIds?: string[];
  scope?: string;
  comment?: string;
}

export interface UpdateRetestRequest {
  scheduledStartDate?: string;
  scheduledEndDate?: string;
  assignedAssessorIds?: string[];
  scope?: string;
  comment?: string;
  status?: RetestStatus;
  /**
   * Revised ratings for the underlying vulnerability; omit to leave unchanged. Sent with the retest
   * rather than through the vulnerability API, which refuses to modify a finalized assessment —
   * and a retest always runs on one.
   */
  severity?: string;
  likelihood?: string;
  impact?: string;
  evidence?: string;
}

/**
 * How far a passing retest closes the finding: 'RETEST_ONLY' leaves the vulnerability untouched
 * (it stays in the remediation queue), or a configured remediation stage id — a non-terminal
 * stage records a completion and leaves it open; the terminal (last configured) stage closes the
 * vulnerability. Ignored on a failing retest.
 */
export type RetestClosure = string;

export interface CompleteRetestRequest {
  result: 'PASS' | 'FAIL';
  comment?: string;
  closure?: RetestClosure;
  /** Revised ratings for the underlying vulnerability; omit to leave unchanged. */
  severity?: string;
  likelihood?: string;
  impact?: string;
  evidence?: string;
}

/**
 * One assessment ready to have its retest report (re)generated: it has at least one completed
 * retest and a retest template on its report template. Backs the "ready for report" list.
 */
export interface RetestReportReady {
  assessmentId: string;
  assessmentName: string;
  applicationId?: string;
  applicationName?: string;
  passedCount: number;
  failedCount: number;
  lastCompletedAt?: string;
  retestReportGeneratedAt?: string;
  hasRetestTemplate: boolean;
}

/**
 * One row of the interleaved remediation queue (server-computed): a vulnerability at/past its SLA
 * warning threshold or an open retest, flattened to a common shape with joined names. Type-specific
 * fields: retestStatus/startDate/endDate on retest rows; lastRetestStatus on vuln rows.
 * vulnerabilityStatus is the underlying vulnerability's status, set on both row types.
 */
export interface RemediationQueueRow {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  vulnerabilityDisplayId?: string | null;
  key: string;
  id: string; // row entity's own id: retest id on retest rows, vuln id on vuln rows
  type: 'VULNERABILITY' | 'RETEST';
  vulnerabilityId: string;
  vulnerabilityName?: string; // null on a retest row whose vuln is gone; UI falls back to the id
  severity?: string;
  assessmentId?: string;
  applicationId?: string;
  applicationName?: string;
  organizationId?: string;
  organizationName?: string;
  dueDate?: string;   // SLA deadline (vuln) / scheduled end date (retest); ISO date
  startDate?: string; // retest only
  endDate?: string;   // retest only
  urgent: boolean;
  warning: boolean;
  vulnerabilityStatus?: string; // the underlying vulnerability's workflow status (both row types)
  retestStatus?: RetestStatus;
  lastRetestStatus?: 'PASSED' | 'FAILED';
  /** Vuln rows: when that same last retest completed (its closed date, else its last update). */
  lastRetestDate?: string;
}

/**
 * Counts for the remediation queue's stat badges, computed server-side with the queue's current
 * filters (but not its bucket selection or completed-retest toggle), so each badge shows how many
 * rows selecting it would yield.
 */
export interface RemediationQueueSummary {
  total: number;
  pastDue: number;
  dueSoon: number;
  retestRequested: number;
  retestScheduled: number;
  retestInProgress: number;
}

// ── Email Configuration ───────────────────────────────────────────────────────

export interface EmailConfig {
  enabled: boolean;
  provider: string;
  host?: string;
  port: number;
  username?: string;
  password?: string; // null when not set, masked (••••••••) when stored
  fromName?: string;
  fromEmail?: string;
  security: string;
  authEnabled: boolean;
  logoBase64?: string;
  logoMimeType?: string;
}

export interface UpdateEmailConfigRequest {
  enabled?: boolean;
  provider?: string;
  host?: string;
  port?: number;
  username?: string;
  password?: string;
  fromName?: string;
  fromEmail?: string;
  security?: string;
  authEnabled?: boolean;
  logoBase64?: string;
  logoMimeType?: string;
}

// ── Notification Preferences ──────────────────────────────────────────────────

export type NotificationCategory =
  | 'MENTION'
  | 'ASSESSMENT_ASSIGNED'
  | 'RETEST_ASSIGNED'
  | 'THREAD_COMMENT'
  | 'RESPONSIBLE_FINDING'
  | 'OTHER';

export interface NotificationPreference {
  category: NotificationCategory;
  /** Human-readable name, supplied by the backend so the UI needs no lookup table. */
  label: string;
  description: string;
  inAppEnabled: boolean;
  emailEnabled: boolean;
}

export interface UpdateNotificationPreferencesRequest {
  preferences: Array<{
    category: NotificationCategory;
    /** Omitted means "leave this channel unchanged". */
    inAppEnabled?: boolean;
    emailEnabled?: boolean;
  }>;
}

// ── White-label branding ──────────────────────────────────────────────────────

/** The single-image slots. Sign-in backgrounds are a collection, not a slot. */
export type BrandingAssetSlot =
  | 'LOGIN_LOGO'
  | 'MENU_LOGO_LARGE'
  | 'MENU_LOGO_SMALL'
  | 'FAVICON';

/**
 * Asset ids for each slot. Null means the shipped Faction default is in use — which is
 * what keeps an instance that has configured nothing looking exactly as it does today.
 */
export interface UpdateBrandingSizesRequest {
  /** Omitted means "leave unchanged"; out-of-range values are clamped server-side. */
  loginLogoHeight?: number;
  menuLogoLargeHeight?: number;
  menuLogoSmallHeight?: number;
}

export interface Branding {
  loginLogoId?: string | null;
  menuLogoLargeId?: string | null;
  menuLogoSmallId?: string | null;
  faviconId?: string | null;
  /** Rendered heights in CSS pixels, already resolved to the slot default when unset. */
  loginLogoHeight: number;
  menuLogoLargeHeight: number;
  menuLogoSmallHeight: number;
  /** Up to four; the sign-in page picks one at random per load. */
  loginBackgroundIds: string[];
  remainingBackgroundSlots: number;
}

// ── Email Notification Settings (admin) ───────────────────────────────────────

/**
 * Who an event's email goes to. These are audiences recorded on an application or an
 * assessment — a stakeholder usually has no login — which is why this is an admin
 * setting rather than a per-user preference like NotificationPreference above.
 */
export type EmailNotificationAudience =
  | 'ASSESSORS'
  | 'STAKEHOLDERS'
  | 'APP_OWNER'
  | 'MENTIONED_USERS'
  | 'ORG_USERS'
  | 'ASSIGNED_USERS';

export interface EmailNotificationEvent {
  /** Settings key, e.g. `ASSESSMENT_CREATED` or `VULNERABILITY_CLOSED:staging`. */
  key: string;
  /** The underlying event name, without any remediation-stage suffix. */
  event: string;
  label: string;
  description: string;
  /** Only these switches are offered for this event. */
  audiences: EmailNotificationAudience[];
  notifyAssessors: boolean;
  notifyStakeholders: boolean;
  notifyAppOwner: boolean;
  includeMentionedUsers: boolean;
  notifyOrgUsers: boolean;
  notifyAssignedUsers: boolean;
  customMessage?: string | null;
  perStage: boolean;
  stageId?: string | null;
  /** Present on per-stage events: which workflow's stage this setting belongs to. */
  workflowId?: string;
  workflowName?: string;
}

export interface EmailNotificationConfig {
  enabled: boolean;
  /** False means nothing will send whatever is switched on here. */
  smtpConfigured: boolean;
  pastDueRepeatCount: number;
  pastDueRepeatIntervalDays: number;
  /** Whether notification emails name applications. */
  includeApplicationNames: boolean;
  /** Whether notification emails name vulnerabilities. */
  includeVulnerabilityNames: boolean;
  events: EmailNotificationEvent[];
}

export interface UpdateEmailNotificationConfigRequest {
  enabled?: boolean;
  pastDueRepeatCount?: number;
  pastDueRepeatIntervalDays?: number;
  includeApplicationNames?: boolean;
  includeVulnerabilityNames?: boolean;
  events?: Array<{
    key: string;
    /** Omitted means "leave this switch unchanged". */
    notifyAssessors?: boolean;
    notifyStakeholders?: boolean;
    notifyAppOwner?: boolean;
    includeMentionedUsers?: boolean;
    notifyOrgUsers?: boolean;
    notifyAssignedUsers?: boolean;
    /** Empty string clears the wording; omitted leaves it unchanged. */
    customMessage?: string;
  }>;
}

// ── Inbound (IMAP) Email Configuration ────────────────────────────────────────

export interface InboundEmailConfig {
  enabled: boolean;
  replyAddress?: string;
  provider: string;
  host?: string;
  port: number;
  username?: string;
  password?: string; // null when not set, masked (••••••••) when stored
  security: string;
  folder: string;
  processedFolder?: string;
  pollIntervalSeconds: number;
  maxMessageBytes: number;
  lastPolledAt?: string;
  lastPollError?: string;
  /** True when a reply actually has somewhere to land — drives the Reply-To on mention emails. */
  replyEnabled: boolean;
}

export interface UpdateInboundEmailConfigRequest {
  enabled?: boolean;
  replyAddress?: string;
  provider?: string;
  host?: string;
  port?: number;
  username?: string;
  password?: string;
  security?: string;
  folder?: string;
  processedFolder?: string;
  pollIntervalSeconds?: number;
  maxMessageBytes?: number;
}

export interface TestEmailRequest {
  to: string;
}

export interface TestEmailResponse {
  success: boolean;
  message: string;
  details?: string;
}

export type AiProviderType =
  | 'OPENAI'
  | 'ANTHROPIC'
  | 'OPENROUTER'
  | 'AZURE_OPENAI'
  | 'OPENAI_COMPATIBLE'
  | 'DELEGATED';

/** A kind of delegated provider the edition offers: `key` is stored as `delegateKey`. */
export interface DelegatedAiKind {
  key: string;
  label: string;
}

export interface AiProviderConfig {
  id: string;
  name: string;
  providerType: AiProviderType;
  baseUrl?: string;
  apiKey?: string; // null when not set, masked (••••••••) when stored
  apiVersion?: string;
  /** Set when providerType is DELEGATED: which delegated kind runs the requests. */
  delegateKey?: string | null;
  models: string[];
  defaultModel?: string;
  enabled: boolean;
  /** The admin's explicit default ("Make default"); at most one provider has it. */
  defaultProvider?: boolean;
}

export interface SaveAiProviderConfigRequest {
  name?: string;
  providerType?: AiProviderType;
  baseUrl?: string;
  apiKey?: string;
  apiVersion?: string;
  delegateKey?: string;
  models?: string[];
  defaultModel?: string;
  enabled?: boolean;
}

export interface TestAiProviderRequest {
  id?: string;
  providerType?: AiProviderType;
  baseUrl?: string;
  apiKey?: string;
  apiVersion?: string;
}

export interface AiModelInfo {
  id: string;
  name: string;
}

export interface TestAiProviderResponse {
  success: boolean;
  message: string;
  details?: string;
  models?: AiModelInfo[];
}

export type AiPromptScope = 'ASSESSMENT' | 'VULNERABILITY';

export interface AiPromptTemplate {
  id: string;
  name: string;
  description?: string;
  scope: AiPromptScope;
  prompt: string;
  providerId?: string;
  model?: string;
  allowWebAccess: boolean;
  enabled: boolean;
}

export interface SaveAiPromptTemplateRequest {
  name?: string;
  description?: string;
  scope?: AiPromptScope;
  prompt?: string;
  providerId?: string;
  model?: string;
  allowWebAccess?: boolean;
  enabled?: boolean;
}

export type ContentTemplateScope = 'ASSESSMENT' | 'VULNERABILITY';

/** How a selected template combines with whatever the editor already holds. */
export type ContentTemplateInsertMode = 'OVERWRITE' | 'PREPEND' | 'APPEND';

export interface ContentTemplate {
  id: string;
  name: string;
  description?: string;
  scope: ContentTemplateScope;
  /** HTML body — the same shape RichTextEditor stores */
  content: string;
  enabled: boolean;
  createdBy?: string;
}

export interface SaveContentTemplateRequest {
  name?: string;
  description?: string;
  scope?: ContentTemplateScope;
  content?: string;
  enabled?: boolean;
}

export type WebSearchProviderType = 'BRAVE' | 'TAVILY' | 'SERPER';

export interface WebSearchConfig {
  enabled: boolean;
  allowInAskAi: boolean;
  provider: WebSearchProviderType;
  apiKey?: string; // null when not set, masked (••••••••) when stored
}

export interface UpdateWebSearchConfigRequest {
  enabled?: boolean;
  allowInAskAi?: boolean;
  provider?: WebSearchProviderType;
  apiKey?: string;
}

export interface AiAnonymizationConfig {
  enabled: boolean;
  presidioUrl?: string;
  scoreThreshold: number;
}

export interface UpdateAiAnonymizationConfigRequest {
  enabled?: boolean;
  presidioUrl?: string;
  scoreThreshold?: number;
}

export interface AiLogConfig {
  enabled: boolean;
  retentionDays: number;
}

export interface UpdateAiLogConfigRequest {
  enabled?: boolean;
}

/** One day's AI token totals, summed across every user, provider and model. */
export interface AiTokenUsageDay {
  date: string;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  requests: number;
}

export interface AiRequestLog {
  id: string;
  createdAt: string;
  username?: string;
  action: string;
  assessmentId?: string;
  vulnerabilityId?: string;
  promptName?: string;
  providerName?: string;
  model?: string;
  anonymizationEnabled: boolean;
  success: boolean;
  errorMessage?: string;
  durationMs: number;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  // detail-only
  requestPayload?: string;
  responseContent?: string;
}

export interface McpServerConfig {
  enabled: boolean;
  endpointPath: string;
}

export interface McpStatus {
  licensed: boolean;
  enabled: boolean;
  endpointPath: string;
}

export interface McpToolCallLog {
  id: string;
  createdAt: string;
  username: string;
  apiKeyId?: string;
  toolName: string;
  arguments?: string;
  assessmentId?: string;
  vulnerabilityId?: string;
  success: boolean;
  errorMessage?: string;
  correlationId?: string;
  durationMs: number;
}

export interface AiPromptSummary {
  id: string;
  name: string;
  description?: string;
  scope: AiPromptScope;
}

export interface ExecuteAiPromptRequest {
  promptId: string;
  assessmentId: string;
  vulnerabilityId?: string;
  currentText?: string;
}

export interface AskAiRequest {
  assessmentId: string;
  vulnerabilityId?: string;
  question: string;
  currentText?: string;
  /** The editor adds the answer below its content, so the model writes only the new part. */
  appendResult?: boolean;
}

export interface AiGenerationResponse {
  success: boolean;
  content?: string;
  message?: string;
  /** Set only on failures the user can act on (e.g. CONNECT_ACCOUNT, CHOOSE_MODEL, NOT_ENTITLED, BUSY, INTERRUPTED). */
  action?: string;
  delegateKey?: string;
}

/** Props for the overlay's control for a delegated-provider failure; `onResolved` re-runs the failed request. */
export interface DelegatedAiActionProps {
  action: string;
  delegateKey: string;
  message?: string;
  onResolved: () => void;
}

export interface SuggestAiTitleRequest {
  assessmentId: string;
  vulnerabilityId?: string;
  description?: string;
  details?: string;
}

export type NotificationTargetType = 'APPLICATION' | 'VULNERABILITY' | 'NOTEBOOK';

export interface Notification {
  id: string;
  username: string;
  title: string;
  message: string;
  type: string;
  link?: string;
  /** What the notification is about — absent on rows recorded before this was captured. */
  targetType?: NotificationTargetType;
  targetId?: string;
  targetName?: string;
  actorUsername?: string;
  actorName?: string;
  /** Plain-text snippet of the comment that triggered it. */
  excerpt?: string;
  read: boolean;
  readAt?: string;
  createdAt: string;
}

export interface ApplicationIdConfig {
  id: string;
  prefix: string;
  nextNumber: number;
  padding: number;
  enabled: boolean;
  createdBy?: string;
  lastUpdatedBy?: string;
  createdAt: string;
  updatedAt: string;
}

// ── Report documents (Finalize panel) ──

export type ReportDocumentType =
  | 'DOCX' | 'PDF' | 'ENCRYPTED_PDF'
  | 'RETEST_DOCX' | 'RETEST_PDF' | 'RETEST_ENCRYPTED_PDF';
export type ReportDocumentStatus = 'GENERATING' | 'COMPLETED' | 'FAILED';

export interface ReportDocumentInfo {
  type: ReportDocumentType;
  status: ReportDocumentStatus;
  available: boolean;
  generatedAt?: string | null;
  errorMessage?: string | null;
}

export interface ReportDocuments {
  documents: ReportDocumentInfo[];
  retestDocuments?: ReportDocumentInfo[];
  retestTemplateAvailable?: boolean;
  reportPassword?: string | null;
}

// ── App Store extensions ──

/** Config entry as declared by an extension's config.json. */
export interface ExtensionConfigEntry {
  type: string;
  value: string;
  [key: string]: unknown;
}

export interface Extension {
  id: string;
  name: string;
  author?: string;
  version?: string;
  url?: string;
  description?: string;
  logoBase64?: string;
  logoMimeType?: string;
  hash?: string;

  enabled: boolean;
  displayOrder: number;

  /** Which hooks the JAR declares. */
  providesAssessment: boolean;
  providesVulnerability: boolean;
  providesVerification: boolean;
  providesInventory: boolean;
  providesReport: boolean;

  /** Which of those hooks are switched on. */
  assessmentEnabled: boolean;
  assessmentOrder: number;
  vulnerabilityEnabled: boolean;
  vulnerabilityOrder: number;
  verificationEnabled: boolean;
  verificationOrder: number;
  inventoryEnabled: boolean;
  inventoryOrder: number;
  reportEnabled: boolean;
  reportOrder: number;

  /** Declared config; password values arrive masked. */
  config: Record<string, ExtensionConfigEntry>;

  createdAt?: string;
  updatedAt?: string;
}

export interface UpdateExtensionRequest {
  enabled?: boolean;
  displayOrder?: number;
  assessmentEnabled?: boolean;
  assessmentOrder?: number;
  vulnerabilityEnabled?: boolean;
  vulnerabilityOrder?: number;
  verificationEnabled?: boolean;
  verificationOrder?: number;
  inventoryEnabled?: boolean;
  inventoryOrder?: number;
  reportEnabled?: boolean;
  reportOrder?: number;
}

export interface ExtensionLog {
  id: string;
  level: string;
  eventType: string;
  message?: string;
  stackTrace?: string;
  timestamp: string;
}

/** An application held in an external system of record, surfaced by an inventory extension. */
export interface ExternalApplication {
  applicationId?: string;
  applicationName?: string;
  distributionList?: string;
  customFields?: Record<string, string>;
}


/**
 * One line of the retest activity log: a retest that was verified, the verdict, and who signed
 * off. Read from the retests themselves — a completed retest is already the record of the event.
 */
export interface RetestCompletionLog {
  /** Short unique ID such as VID-12; null on legacy rows not yet backfilled. */
  vulnerabilityDisplayId?: string | null;
  retestId: string;
  /** PASSED or FAILED. */
  status: string;
  /** PASS or FAIL, as recorded by the verifier. */
  result?: string;
  completedAt?: string;
  completedBy?: string;
  completedByName?: string;
  vulnerabilityId?: string;
  vulnerabilityName?: string;
  severity?: VulnerabilitySeverity;
  assessmentId?: string;
  assessmentName?: string;
  applicationId?: string;
  applicationName?: string;
  organizationId?: string;
  organizationName?: string;
  comment?: string;
}

/** Pass/fail totals for a window of the retest activity log. */
export interface RetestActivitySummary {
  passed: number;
  failed: number;
  /** Passed + failed; cancelled retests are not completions and are counted nowhere. */
  total: number;
}


/** Feature keys from the backend `Feature` enum. Paid capabilities, all-or-nothing. */
export type FeatureKey =
  | 'sso'
  | 'encrypted_pdf'
  | 'branding'
  | 'inbound_email'
  | 'ai_observability'
  | 'external_owners'
  | 'custom_roles'
  | 'report_sections'
  | 'custom_workflows'
  | 'mcp_server'
  | 'team_scheduling'
  | 'user_fields';

/** Quota keys from the backend `Quota` enum. Capabilities that ship, but capped. */
export type QuotaKey = 'ai_providers' | 'ai_prompts' | 'extensions';

/**
 * What this build includes. Read once at sign-in; every diamond badge and quota
 * counter in the UI derives from it.
 */
export interface EditionStatus {
  edition: 'COMMUNITY' | 'ENTERPRISE';
  features: Record<FeatureKey, boolean>;
  /** Absent key means no cap — unlimited quotas are omitted rather than sent as a huge number. */
  limits: Partial<Record<QuotaKey, number>>;
  usage: Record<QuotaKey, number>;
  upgradeUrl: string;
  /**
   * Whether this install lists each assessment type under Your Assessments. An install
   * preference rather than an edition capability, which is why it sits beside `features`.
   */
  assessmentTypeMenu?: boolean;
}

/** Body of a 402. `code` is what to branch on; `message` is for people. */
export interface UpgradeRequired {
  code: string;
  /** Heading to show instead of the default; only used for codes the dialog does not know. */
  title?: string;
  /** Text for the link at `upgradeUrl`; defaults to a neutral label. */
  linkLabel?: string;
  feature?: FeatureKey;
  quota?: QuotaKey;
  limit?: number;
  message: string;
  upgradeUrl?: string;
}

/** The installation's password and sign-in rules, set by an administrator. */
export interface PasswordPolicy {
  maxFailedLoginAttempts: number;
  /** 0 means the account stays locked until an administrator re-enables it. */
  lockoutDurationMinutes: number;
  minimumLength: number;
  requireUppercase: boolean;
  requireLowercase: boolean;
  requireDigit: boolean;
  requireSymbol: boolean;
}

/** What this installation calls organizations and sub-organizations. */
export interface TerminologyConfig {
  organizationSingular: string;
  organizationPlural: string;
  subOrganizationSingular: string;
  subOrganizationPlural: string;
  /**
   * What this installation calls each severity. Labels only — the API still sends and accepts
   * CRITICAL..INFORMATIONAL, so filters, sorting and exports are unaffected by a rename.
   */
  severityCritical: string;
  severityHigh: string;
  severityMedium: string;
  severityLow: string;
  severityInformational: string;
}

/** The role an administrator is currently viewing the app as. Names are null when the record was deleted. */
export interface AssumedRole {
  roleId: string;
  roleName: string | null;
  organizationId?: string | null;
  organizationName?: string | null;
  subOrganizationId?: string | null;
  subOrganizationName?: string | null;
  readOnly: boolean;
}

/** `POST /auth/assume-role`: a flat object (no envelope) carrying the assumed JWT. */
export interface AssumeRoleResponse {
  token: string;
  username: string;
  authorities: string[];
  isInternal: boolean;
  assumed: AssumedRole;
}

export interface AssumeRoleRequest {
  roleId: string;
  organizationId?: string | null;
  subOrganizationId?: string | null;
}

export interface AssumeRoleOption {
  id: string;
  name: string;
  description?: string | null;
  externalRole: boolean;
}

/** `GET /auth/assume-role/options`: recent views (newest first, max 3) and every assumable role. */
export interface AssumeRoleOptions {
  recent: AssumedRole[];
  roles: AssumeRoleOption[];
}

/** One row of `GET /admin/logs/role-assumptions`. RESUME rows have null role/organization fields. */
export interface RoleAssumptionLog {
  id: string;
  userId: string;
  username: string;
  action: 'ASSUME' | 'RESUME';
  roleId: string | null;
  roleName: string | null;
  organizationId: string | null;
  organizationName: string | null;
  subOrganizationId: string | null;
  subOrganizationName: string | null;
  createdAt: string;
}

/** Props for extra sections an edition can add below an application's URLs. Saves through its own endpoint. */
export interface ApplicationLifecycleBannerProps {
  applicationId: string;
}

/** A tab an edition can add to a page's tab strip. */
export interface ExtraTab {
  key: string;
  label: string;
  render: () => React.ReactNode;
}

/** Asks the user to confirm a status change; resolves false to cancel the save. */
export type StatusChangeConfirm = (args: { applicationId?: string; from?: ApplicationStatus; to: ApplicationStatus }) => Promise<boolean>;

export interface ApplicationExtraSectionsProps {
  applicationId: string;
  canEdit: boolean;
}

/** Props for extra sections an edition can add to the AI configuration page; `onChanged` refetches the page's providers. */
export interface AiConfigExtraSectionsProps {
  onChanged: () => void;
}

/** One row of `GET /admin/logs/access`. `createdAt` is UTC with no zone suffix. */
export interface UserAccessLog {
  id: string;
  createdAt: string;
  event: 'SIGN_IN' | 'SIGN_IN_FAILED' | 'SIGN_OUT';
  method: 'PASSWORD' | 'SSO' | null;
  userId: string | null;
  /** What was typed for a failed sign-in with no matching account. */
  username: string | null;
  failureReason: 'BAD_CREDENTIALS' | 'ACCOUNT_DISABLED' | 'ACCOUNT_LOCKED' | 'SSO_REJECTED' | 'OTHER' | null;
  ipAddress: string | null;
  userAgent: string | null;
}

/**
 * One field of a user activity entry. Both values null means "changed" with nothing to show; a
 * collection change has a null `before` and an `after` like "+ a, − b".
 */
export interface UserActivityChange {
  field: string;
  before: string | null;
  after: string | null;
}

/** One row of `GET /admin/logs/activity`. `summary` begins with the actor's username. */
export interface UserActivityLog {
  id: string;
  createdAt: string;
  username: string | null;
  via: 'WEB' | 'API_KEY' | 'MCP' | null;
  viaName: string | null;
  viewingAs: string | null;
  verb: string;
  recordType: string;
  recordId: string | null;
  recordName: string | null;
  context: string | null;
  summary: string;
  changes: UserActivityChange[];
  ipAddress: string | null;
}

/** `GET /admin/logs/retention` — days every log is kept, and the allowed range. */
export interface LogRetention {
  days: number;
  minDays: number;
  maxDays: number;
}

// ── Vulnerabilities list drill-down (address params of /vulnerabilities) ──────
export type VulnStatusGroup = 'OPEN' | 'CLOSED' | 'EXCEPTION';
export type VulnSlaState = 'WITHIN' | 'OUTSIDE';
export type VulnExceptionState = 'ACTIVE' | 'EXPIRING' | 'EXPIRED';
/**
 * none: no planned date; planned: a date is set and has not passed; past: the date has passed on a
 * finding that is still open; any: a date is set, whether or not it has passed.
 */
export type VulnRemediationPlanFilter = 'none' | 'planned' | 'past' | 'any';

/** The filters the Vulnerabilities page reads from its address; built into a link by `vulnerabilitiesLink`. */
export interface VulnDrilldownFilters {
  tracked?: boolean;
  statusGroup?: VulnStatusGroup;
  slaState?: VulnSlaState;
  exceptionState?: VulnExceptionState;
  remediationPlan?: VulnRemediationPlanFilter;
  organizationIds?: string[];
  subOrganizationId?: string;
  assessmentTypeIds?: string[];
  applicationIds?: string[];
  /** Opened-date range bounds as plain `YYYY-MM-DD` dates (inclusive); the page widens them to day bounds. */
  openedFrom?: string;
  openedTo?: string;
  severities?: string[];
  includeClosed?: boolean;
}

// ── Organizational Dashboard (GET /organization-dashboard/summary) ────────────
/** What the Organizational Dashboard shows and how it tracks exceptions; edited under Assessment Config. */
export interface OrganizationDashboardConfig {
  showExceptions: boolean;
  showPlannedRemediation: boolean;
  /** On: an exception takes a finding out of the open and SLA counts and extends its due date. */
  exceptionsOverrideSla: boolean;
}

/**
 * Counts for the Organizational Dashboard. Every top-level count is over tracked findings only
 * (severity has an SLA in the finding's own workflow). Both maps are keyed by severity enum name,
 * ordered CRITICAL → INFORMATIONAL, and omit severities with a count of 0.
 */
export interface OrganizationDashboard {
  total: number;
  open: number;
  closed: number;
  exceptions: number;
  withinSla: number;
  outsideSla: number;
  exceptionActive: number;
  exceptionExpiring: number;
  exceptionExpired: number;
  severities: Record<string, number>;
  /** Same shape as `severities`, counting only open tracked findings. */
  openSeverities: Record<string, number>;
  /** Findings left out of every tile because their severity has no SLA in their workflow. */
  notCounted: number;
  /** Per severity name, most severe first, then `NONE` for findings with no severity; sums to `notCounted`. */
  notCountedBySeverity: Record<string, number>;
  /** Open findings with a planned remediation date, and how many of them are inside / past it. */
  plannedTotal: number;
  plannedWithin: number;
  plannedOutside: number;
}

export interface OrganizationDashboardFilters {
  organizationIds?: string[];
  subOrganizationId?: string;
  assessmentTypeIds?: string[];
  applicationIds?: string[];
  /**
   * Opened-date range bounds as ISO date-times without a zone, inclusive: `YYYY-MM-DDT00:00:00` for
   * from, `YYYY-MM-DDT23:59:59` for to. A bare date is rejected by the server.
   */
  openedFrom?: string;
  openedTo?: string;
}

export interface VulnerabilityIdConfig {
  prefix: string;
  nextId: string;
}
