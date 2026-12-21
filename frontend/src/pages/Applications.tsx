import { useEffect, useState, useCallback, useMemo } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { initialSearchFromUrl } from '../utils/searchParam';
import { Eye, Trash2, Plus, Network, X, ShieldCheck, ShieldAlert, Upload, Download, AlertTriangle } from 'lucide-react';
import ApplicationsAssessmentsTab from './ApplicationsAssessmentsTab';
import VulnerabilitiesView from './VulnerabilitiesView';
import VulnSummaryPanel from '../components/VulnSummaryPanel';
import { applicationsApi, organizationsApi, entityFieldsApi, regionConfigApi, subOrganizationsApi } from '../api';
import type { Application, CreateApplicationRequest, UpdateApplicationRequest, ApplicationStatus, ApplicationUrl, Stakeholder, AppOwner, Organization, SubOrganization, ApplicationImportResult, ApplicationImportPlan, UserDefinedField } from '../types';
import RichTextEditor from '../components/RichTextEditor';
import DataTable, { Column, PaginationInfo, SortState, sortParam } from '../components/DataTable';
import { MultiSelect } from '../components/SearchableSelect';
import Page from '../components/Page';
import ConfirmDialog from '../components/ConfirmDialog';
import ApplicationUrlsEditor from '../components/ApplicationUrlsEditor';
import ApplicationHost from '../components/ApplicationHost';
import { primaryOf } from '../utils/applicationUrls';
import {
  Modal,
  Button,
  IconButton,
  ActionButtons,
  Badge,
  FormGroup,
  FormLabel,
  FormRow,
  Input,
  Select,
} from '../components';
import '../components/SearchableSelect.css';
import './Applications.css';
import { useApplicationsExtraTabs } from '@enterprise';
import { useTerminology } from '../context/TerminologyContext';
import { applicationStatusLabel } from '../utils/applicationStatus';

const APPLICATION_STATUS_COLORS: Record<ApplicationStatus, 'success' | 'warning' | 'info' | 'danger'> = {
  PRODUCTION: 'success',
  DEVELOPMENT: 'info',
  STAGING: 'warning',
  TESTING: 'info',
  DECOMMISSIONED: 'danger',
  PLANNED: 'warning',
};

/** Filter options for the status pill; the same set the create/edit form offers. */
const APPLICATION_STATUSES = Object.keys(APPLICATION_STATUS_COLORS) as ApplicationStatus[];

const COMMON_TECHNOLOGIES = [
  'Java', 'JavaScript', 'TypeScript', 'Python', 'C#', 'Go', 'Rust', 'PHP',
  'React', 'Angular', 'Vue', 'Node.js', 'Spring Boot', '.NET', 'Django', 'Flask',
  'PostgreSQL', 'MySQL', 'MongoDB', 'Redis', 'Oracle', 'SQL Server',
  'AWS', 'Azure', 'GCP', 'Docker', 'Kubernetes', 'Jenkins',
  'REST API', 'GraphQL', 'gRPC', 'Apache', 'Nginx', 'Tomcat',
];

type ApplicationsTab = string;

/** "1 application" / "12 applications", above a list in the upload preview. */
const countLabel = (n: number) => `${n} application${n === 1 ? '' : 's'}`;

export default function Applications() {
  const { organizationPlural, organizationSingular, subOrganizationPlural } = useTerminology();
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const tabParam = searchParams.get('tab');
  const extraTabs = useApplicationsExtraTabs();
  const [activeTab, setActiveTab] = useState<ApplicationsTab>(
    tabParam === 'applications' || tabParam === 'assessments' || tabParam === 'vulnerabilities'
      || (tabParam !== null && extraTabs.some((t) => t.key === tabParam))
      ? tabParam!
      : 'applications'
  );
  const [applications, setApplications] = useState<Application[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [showModal, setShowModal] = useState(false);
  const [organizations, setOrganizations] = useState<Organization[]>([]);

  const user = JSON.parse(localStorage.getItem('user') || '{}');
  const authorities: string[] = user.authorities || [];

  const [pagination, setPagination] = useState<PaginationInfo>({
    page: 0,
    pageSize: 10,
    total: 0,
    totalPages: 0,
  });

  const [searchQuery, setSearchQuery] = useState(initialSearchFromUrl);
  const [sort, setSort] = useState<SortState | null>(null);
  // Multi-select filters, each matched as "any of". New field names, so a single value saved by the
  // earlier single-select build is simply ignored rather than mis-read.
  const [filterOrganizations, setFilterOrganizations] = useState<string[]>([]);
  const [filterSubOrganizations, setFilterSubOrganizations] = useState<string[]>([]);
  const [filterStatuses, setFilterStatuses] = useState<ApplicationStatus[]>([]);
  // Survey-answer text filter. The URL (?surveyText=) is the source of truth so global search's
  // "See all" links and reloads work; the input keeps a draft that is debounced into the URL.
  const surveyText = searchParams.get('surveyText') ?? '';
  const [surveyDraft, setSurveyDraft] = useState(surveyText);
  // Every division the user can see, so the picker works with or without an organization chosen.
  const [subOrganizations, setSubOrganizations] = useState<SubOrganization[]>([]);

  // CSV sync (admins only)
  const [showImport, setShowImport] = useState(false);
  const [importFile, setImportFile] = useState<File | null>(null);
  const [importing, setImporting] = useState(false);
  const [importResult, setImportResult] = useState<ApplicationImportResult | null>(null);
  const [importError, setImportError] = useState('');
  const [importPlan, setImportPlan] = useState<ApplicationImportPlan | null>(null);
  const [acknowledgeRetired, setAcknowledgeRetired] = useState(false);
  const [importFormats, setImportFormats] = useState<string[]>([]);

  const [regions, setRegions] = useState<string[]>([]);

  // Form state
  const [formData, setFormData] = useState({
    name: '',
    appId: '',
    description: '',
    status: 'DEVELOPMENT' as ApplicationStatus,
    organizationId: '',
    region: 'Global',
    applicationType: '',
    assessmentFrequency: 'Ad Hoc',
  });

  const [urls, setUrls] = useState<ApplicationUrl[]>([]);

  const [stakeholders, setStakeholders] = useState<Stakeholder[]>([]);
  const [newStakeholder, setNewStakeholder] = useState({ name: '', email: '', role: '' });

  const [technologies, setTechnologies] = useState<string[]>([]);
  const [newTechnology, setNewTechnology] = useState('');

  const [appOwner, setAppOwner] = useState<AppOwner>({ fullName: '', email: '' });

  const [fieldDefinitions, setFieldDefinitions] = useState<UserDefinedField[]>([]);
  const [fieldValues, setFieldValues] = useState<Record<string, string>>({});

  useEffect(() => {
    regionConfigApi.getRegions().then(setRegions).catch(() => {});
  }, []);

  const applySurveyText = (value: string) => {
    setSearchParams((prev) => {
      const next = new URLSearchParams(prev);
      if (value) next.set('surveyText', value); else next.delete('surveyText');
      return next;
    }, { replace: true });
  };

  // Keep the input in step when the URL changes underneath it (chip removed, new "See all" link).
  useEffect(() => { setSurveyDraft(surveyText); }, [surveyText]);

  useEffect(() => {
    const trimmed = surveyDraft.trim();
    if (trimmed === surveyText) return;
    const timer = setTimeout(() => applySurveyText(trimmed), 400);
    return () => clearTimeout(timer);
  }, [surveyDraft]);

  // A changed survey filter always starts again from the first page.
  useEffect(() => {
    setPagination((prev) => (prev.page === 0 ? prev : { ...prev, page: 0 }));
  }, [surveyText]);

  useEffect(() => {
    loadApplications();
    loadOrganizations();
    loadFieldDefinitions();
  }, [pagination.page, pagination.pageSize, searchQuery, sort,
      filterOrganizations, filterSubOrganizations, filterStatuses, surveyText]);

  useEffect(() => {
    subOrganizationsApi.listAll()
      .then((res) => setSubOrganizations(res.data || []))
      .catch(() => setSubOrganizations([]));
  }, []);

  const loadApplications = async () => {
    try {
      setLoading(true);
      setError('');
      const response = await applicationsApi.getAll(
        pagination.page, pagination.pageSize, searchQuery, sortParam(sort),
        {
          organizationIds: filterOrganizations,
          subOrganizationIds: filterSubOrganizations,
          statuses: filterStatuses,
          surveyText: surveyText || undefined,
        });
      if (response.data) {
        setApplications(response.data);
        setPagination({
          page: response.pagination?.page || 0,
          pageSize: response.pagination?.size || 10,
          total: response.pagination?.totalElements || 0,
          totalPages: response.pagination?.totalPages || 0,
        });
      }
    } catch (err: any) {
      setError(err.response?.data?.message || 'Failed to load applications');
    } finally {
      setLoading(false);
    }
  };

  const loadOrganizations = async () => {
    const canReadOrgs = authorities.includes('super_admin') ||
      authorities.some((a) => a.match(/^organizations:read/));
    if (!canReadOrgs) return;
    try {
      const response = await organizationsApi.getAll(0, 1000);
      if (response.data) {
        setOrganizations(response.data);
      }
    } catch (err: any) {
      console.error('Failed to load organizations:', err);
    }
  };

  const loadFieldDefinitions = async () => {
    try {
      const response = await entityFieldsApi.getConfig('APPLICATION');
      if (response.data) {
        const sorted = [...(response.data.fieldDefinitions || [])].sort(
          (a, b) => (a.displayOrder ?? 0) - (b.displayOrder ?? 0)
        );
        setFieldDefinitions(sorted);
      }
    } catch (err: any) {
      console.error('Failed to load application field definitions:', err);
    }
  };


  const resetForm = () => {
    setFormData({
      name: '',
      appId: '',
      description: '',
      status: 'DEVELOPMENT',
      organizationId: '',
      region: 'Global',
      applicationType: '',
      assessmentFrequency: 'Ad Hoc',
    });
    setUrls([]);
    setStakeholders([]);
    setNewStakeholder({ name: '', email: '', role: '' });
    setTechnologies([]);
    setNewTechnology('');
    setAppOwner({ fullName: '', email: '' });
    setFieldValues({});
  };

  const handleCreate = () => {
    resetForm();
    setShowModal(true);
  };

  const handleEdit = (application: Application) => {
    navigate(`/applications/${application.id}/edit`);
  };

  const handleDelete = async (id: string) => {
    if (!confirm('Are you sure you want to delete this application?')) return;

    try {
      await applicationsApi.delete(id);
      await loadApplications();
    } catch (err: any) {
      setError(err.response?.data?.message || 'Failed to delete application');
    }
  };

  const handleAddStakeholder = () => {
    if (!newStakeholder.name || !newStakeholder.email || !newStakeholder.role) return;

    // Validate email format
    const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
    if (!emailRegex.test(newStakeholder.email)) {
      setError('Please enter a valid email address');
      return;
    }

    setStakeholders([...stakeholders, { ...newStakeholder }]);
    setNewStakeholder({ name: '', email: '', role: '' });
  };

  const handleRemoveStakeholder = (index: number) => {
    setStakeholders(stakeholders.filter((_, i) => i !== index));
  };

  const handleAddTechnology = () => {
    if (newTechnology && !technologies.includes(newTechnology)) {
      setTechnologies([...technologies, newTechnology]);
      setNewTechnology('');
    }
  };

  const handleToggleTechnology = (tech: string) => {
    if (technologies.includes(tech)) {
      setTechnologies(technologies.filter((t) => t !== tech));
    } else {
      setTechnologies([...technologies, tech]);
    }
  };

  const handleRemoveTechnology = (tech: string) => {
    setTechnologies(technologies.filter((t) => t !== tech));
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');

    try {
      const requestData: CreateApplicationRequest | UpdateApplicationRequest = {
        ...formData,
        organizationId: formData.organizationId || undefined, // Convert empty string to undefined
        urls: urls.length > 0 ? urls : undefined,
        stakeHolders: stakeholders.length > 0 ? stakeholders : undefined,
        technologies: technologies.length > 0 ? technologies : undefined,
        appOwner: appOwner.fullName && appOwner.email ? appOwner : undefined,
        fieldValues: Object.keys(fieldValues).length > 0 ? fieldValues : undefined,
      };

      await applicationsApi.create(requestData as CreateApplicationRequest);

      setShowModal(false);
      await loadApplications();
    } catch (err: any) {
      setError(err.response?.data?.message || 'Failed to create application');
    }
  };

  const handlePageChange = useCallback((page: number) => {
    setPagination((prev) => ({ ...prev, page }));
  }, []);

  const handlePageSizeChange = useCallback((pageSize: number) => {
    setPagination((prev) => ({ ...prev, page: 0, pageSize }));
  }, []);

  const handleSearchChange = useCallback((search: string) => {
    setSearchQuery(search);
    setPagination((prev) => ({ ...prev, page: 0 }));
  }, []);

  // Re-sorting reshuffles the whole result set, so the current page number is
  // meaningless afterwards — go back to the first page.
  const handleSortChange = useCallback((next: SortState | null) => {
    setSort(next);
    setPagination((prev) => ({ ...prev, page: 0 }));
  }, []);

  const formatTechnologies = (technologies?: string[]) => {
    if (!technologies || technologies.length === 0) return 'None';
    return technologies.slice(0, 3).join(', ') + (technologies.length > 3 ? '...' : '');
  };

  const formatStatus = (status?: ApplicationStatus) => {
    if (!status) return <Badge variant="info">Unknown</Badge>;
    return <Badge variant={APPLICATION_STATUS_COLORS[status]}>{status}</Badge>;
  };

  const truncateDescription = (html: string) => {
    const text = html.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
    return text.length > 100 ? text.slice(0, 100).trimEnd() + '…' : text;
  };

  const openImport = () => {
    setImportFile(null);
    setImportResult(null);
    setImportError('');
    setShowImport(true);
    applicationsApi.importFormats()
      .then((res) => setImportFormats(res.data || []))
      .catch(() => setImportFormats([]));
  };

  const handleDownloadTemplate = async () => {
    try {
      const blob = await applicationsApi.importTemplate();
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'application-import-template.csv';
      document.body.appendChild(a);
      a.click();
      window.URL.revokeObjectURL(url);
      document.body.removeChild(a);
    } catch (err: any) {
      setImportError(err.response?.data?.message || 'Failed to download the template');
    }
  };

  /** Previews first; a file that would decommission or restore applications waits for confirmation. */
  const handleImport = async () => {
    if (!importFile) return;
    try {
      setImporting(true);
      setImportError('');
      setAcknowledgeRetired(false);
      const preview = await applicationsApi.importPreview(importFile);
      const plan = preview.data;
      if (!plan) {
        setImportError('The preview returned no result, so nothing was synced. Try again.');
        return;
      }
      if (plan.decommissions.length > 0 || plan.refusal || plan.note) {
        setImportPlan(plan);
        return;
      }
      await runImport(plan.fingerprint);
    } catch (err: any) {
      setImportError(err.response?.data?.message || 'Failed to sync applications');
    } finally {
      setImporting(false);
    }
  };

  const runImport = async (fingerprint?: string, acknowledged = false) => {
    try {
      setImporting(true);
      setImportError('');
      const response = await applicationsApi.importCsv(importFile!, fingerprint, acknowledged);
      setImportResult(response.data ?? null);
      // Rows already applied, so show the new state behind the dialog.
      loadApplications();
      loadOrganizations();
      subOrganizationsApi.listAll()
        .then((res) => setSubOrganizations(res.data || []))
        .catch(() => {});
    } catch (err: any) {
      setImportError(err.response?.data?.code === 'IMPORT_PLAN_CHANGED'
        ? 'The file or the applications changed since the preview. Preview again.'
        : err.response?.data?.message || 'Failed to sync applications');
    } finally {
      setImporting(false);
    }
  };

  const confirmImportPlan = async () => {
    const plan = importPlan;
    setImportPlan(null);
    await runImport(plan?.fingerprint, acknowledgeRetired);
  };

  /** Ticking the override re-runs the preview with it, so the plan shown is the one that will be applied. */
  const toggleAcknowledgeRetired = async (checked: boolean) => {
    if (!importFile) return;
    try {
      setImporting(true);
      setImportError('');
      const preview = await applicationsApi.importPreview(importFile, checked);
      if (preview.data) {
        setImportPlan(preview.data);
        setAcknowledgeRetired(checked);
      }
    } catch (err: any) {
      setImportPlan(null);
      setImportError(err.response?.data?.message || 'Failed to preview the sync');
    } finally {
      setImporting(false);
    }
  };

  // Check permissions
  const canCreate = authorities.includes('super_admin') || authorities.includes('applications:create:all');
  const canEdit = authorities.includes('super_admin') || authorities.includes('applications:edit:all') || authorities.includes('applications:read:owned') || authorities.includes('applications:edit:org');
  const canDelete = authorities.includes('super_admin') || authorities.includes('applications:delete:all');
  const canView = authorities.includes('super_admin') || authorities.some((a) => a.startsWith('applications:read'));
  // The CSV sync writes across every organization, so it is administrators only — the same gate
  // the backend enforces.
  const isAdmin = authorities.includes('super_admin');

  // Divisions belong to an organization, so once one is picked only its own are offered. With no
  // organization chosen the names are ambiguous across organizations, so they carry the owner.
  const subOrgOptions = useMemo(() => {
    const scoped = filterOrganizations.length > 0
      ? subOrganizations.filter((sub) => filterOrganizations.includes(sub.organizationId))
      : subOrganizations;
    return scoped.map((sub) => ({
      value: sub.id,
      label: filterOrganizations.length === 1 || !sub.organizationName
        ? sub.name
        : `${sub.name} — ${sub.organizationName}`,
    }));
  }, [subOrganizations, filterOrganizations]);

  const orgNameById = useMemo(() => {
    const map: Record<string, string> = {};
    for (const org of organizations) map[org.id] = org.name;
    return map;
  }, [organizations]);

 const columns: Column<Application>[] = [
    {
      header: 'App ID',
      sortKey: 'appId',
      render: (app) => (
        <span className="font-mono cell-nowrap" style={{ fontSize: '0.875rem', color: '#2563eb' }}>
          {app.appId || '—'}
        </span>
      ),
    },
    {
      header: 'Name',
      sortKey: 'name',
      width: '100%',
      render: (app) => (
        <div className="cell-fill">
          <div className="font-medium cell-truncate" title={app.name}>{app.name}</div>
          {app.description && (
            <div className="text-sm text-muted cell-truncate" title={truncateDescription(app.description)}>
              {/* Descriptions are rich HTML now — show a plain-text summary in the table */}
              {truncateDescription(app.description)}
            </div>
          )}
        </div>
      ),
    },
    {
      header: 'Host / URL',
      render: (app) => (
        <ApplicationHost
          primary={primaryOf(app.urls)?.url}
          count={app.urls?.length}
          others={app.urls?.filter((u) => u !== primaryOf(app.urls)).map((u) => u.url)}
        />
      ),
    },
    {
      header: organizationSingular,
      render: (app) => {
        const org = (app.organizationId && orgNameById[app.organizationId]) || '—';
        return <span className="cell-truncate" title={org}>{org}</span>;
      },
    },
    {
      header: 'Status',
      sortKey: 'status',
      render: (app) => formatStatus(app.status),
    },
    {
      header: 'Technologies',
      render: (app) => formatTechnologies(app.technologies),
    },
    {
      // Not sortable: the cell shows appOwner.fullName and falls back to ownerName, so
      // ordering by either column alone would disagree with what's on screen.
      header: 'Owner',
      render: (app) => {
        if (app.appOwner) {
          return (
            <div>
              <div className="font-medium cell-truncate" title={app.appOwner.fullName}>{app.appOwner.fullName}</div>
              <div className="text-sm text-muted cell-truncate" title={app.appOwner.email}>
                <a href={`mailto:${app.appOwner.email}`} className="link">
                  {app.appOwner.email}
                </a>
              </div>
            </div>
          );
        }
        if (app.ownerName) {
          return (
            <div>
              <div className="font-medium cell-truncate" title={app.ownerName}>{app.ownerName}</div>
              {app.ownerEmail && (
                <div className="text-sm text-muted cell-truncate" title={app.ownerEmail}>
                  <a href={`mailto:${app.ownerEmail}`} className="link">
                    {app.ownerEmail}
                  </a>
                </div>
              )}
            </div>
          );
        }
        return 'N/A';
      },
    },
    {
      header: 'Open Issues',
      render: (app) => {
        const count = app.openIssueCount || 0;
        if (count === 0) {
          return (
          <span title="No open tracked issues">
            <ShieldCheck size={20} color="#22c55e" strokeWidth={1.75} />
          </span>
        );
        }
        return (
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.35rem', color: '#f97316', fontWeight: 600, fontSize: '0.875rem' }}>
            <ShieldAlert size={20} strokeWidth={1.75} />
            {count}
          </span>
        );
      },
    },
    {
      header: 'Actions',
      render: (app) => (
        <ActionButtons>
          {(canEdit || canView) && (
            <IconButton
              icon={Eye}
              onClick={() => handleEdit(app)}
              title="View"
            />
          )}
          {canDelete && <IconButton icon={Trash2} onClick={() => handleDelete(app.id)} variant="delete" title="Delete" />}
          <IconButton icon={Network} onClick={() => {/* TODO: View connections */}} title="View Connections" />
        </ActionButtons>
      ),
    },
  ];

  return (
    <Page className="applications-page">
      {/* Pane-level global vulnerability summary — shown above all tabs, fetched once, does not
          reload on tab switch, and deliberately not wired to any tab's filters. */}
      <VulnSummaryPanel />

      {/* Tab Navigation */}
      <div className="app-tab-nav">
        <button
          className={`app-tab-btn${activeTab === 'applications' ? ' active' : ''}`}
          onClick={() => setActiveTab('applications')}
        >
          All Applications
        </button>
        <button
          className={`app-tab-btn${activeTab === 'assessments' ? ' active' : ''}`}
          onClick={() => setActiveTab('assessments')}
        >
          All Assessments
        </button>
        <button
          className={`app-tab-btn${activeTab === 'vulnerabilities' ? ' active' : ''}`}
          onClick={() => setActiveTab('vulnerabilities')}
        >
          All Vulnerabilities
        </button>
        {extraTabs.map((t) => (
          <button
            key={t.key}
            className={`app-tab-btn${activeTab === t.key ? ' active' : ''}`}
            onClick={() => setActiveTab(t.key)}
          >
            {t.label}
          </button>
        ))}
        <div className={`app-tab-actions${activeTab === 'applications' ? '' : ' app-tab-action--hidden'}`}>
          {isAdmin && (
            <Button variant="secondary" onClick={openImport} icon={Upload}>
              Sync from CSV
            </Button>
          )}
          {canCreate && (
            <Button onClick={handleCreate} icon={Plus}>
              Create Application
            </Button>
          )}
        </div>
      </div>

      {activeTab === 'applications' ? (
        <DataTable
          columns={columns}
          data={applications}
          loading={loading}
          pagination={pagination}
          onPageChange={handlePageChange}
          onPageSizeChange={handlePageSizeChange}
          onSearchChange={handleSearchChange}
          initialSearch={searchQuery}
          searchPlaceholder="Search name, app ID, host, organization or owner"
          emptyMessage="No applications found"
          idAccessor="id"
          sort={sort}
          onSortChange={handleSortChange}
          onRowClick={(canEdit || canView) ? handleEdit : undefined}
          headerChildren={
            <div className="ss-filter-bar">
              <MultiSelect
                selected={filterOrganizations}
                onChange={(values) => {
                  setFilterOrganizations(values);
                  // A chosen division outside every selected organization can no longer match —
                  // drop it rather than filter by something the organization filter excludes.
                  if (values.length > 0) {
                    setFilterSubOrganizations((prev) => prev.filter((id) => {
                      const sub = subOrganizations.find((s) => s.id === id);
                      return !sub || values.includes(sub.organizationId);
                    }));
                  }
                  setPagination((prev) => ({ ...prev, page: 0 }));
                }}
                options={organizations.map((org) => ({ value: org.id, label: org.name }))}
                placeholder={`All ${organizationPlural}`}
              />
              <MultiSelect
                selected={filterSubOrganizations}
                onChange={(values) => {
                  setFilterSubOrganizations(values);
                  setPagination((prev) => ({ ...prev, page: 0 }));
                }}
                options={subOrgOptions}
                placeholder={`All ${subOrganizationPlural}`}
                searchable={false}
              />
              <MultiSelect
                selected={filterStatuses}
                onChange={(values) => {
                  setFilterStatuses(values as ApplicationStatus[]);
                  setPagination((prev) => ({ ...prev, page: 0 }));
                }}
                options={APPLICATION_STATUSES.map((s) => ({ value: s, label: s }))}
                placeholder="All Statuses"
                searchable={false}
              />
              <input
                type="search"
                className="form-input"
                style={{ height: '2.125rem', minWidth: '14rem', fontSize: '0.8125rem' }}
                value={surveyDraft}
                onChange={(e) => setSurveyDraft(e.target.value)}
                placeholder="Survey answers contain…"
                aria-label="Survey answers contain…"
              />
            </div>
          }
          filterChips={surveyText ? [{
            key: 'surveyText',
            label: `Survey answers: ${surveyText}`,
            onRemove: () => { setSurveyDraft(''); applySurveyText(''); },
          }] : []}
          onClearFilters={() => {
            setSurveyDraft(''); applySurveyText('');
            setFilterOrganizations([]); setFilterSubOrganizations([]); setFilterStatuses([]);
          }}
        />
      ) : activeTab === 'vulnerabilities' ? (
        <VulnerabilitiesView />
      ) : activeTab === 'assessments' ? (
        <ApplicationsAssessmentsTab />
      ) : (
        extraTabs.find((t) => t.key === activeTab)?.render()
      )}

      <Modal
        isOpen={showImport}
        onClose={() => setShowImport(false)}
        title="Sync Applications from CSV"
        size="lg"
        footer={
          <>
            <Button variant="secondary" onClick={() => setShowImport(false)}>
              {importResult ? 'Close' : 'Cancel'}
            </Button>
            <Button
              variant="primary"
              onClick={handleImport}
              disabled={!importFile || importing}
            >
              {importing ? 'Syncing…' : 'Sync'}
            </Button>
          </>
        }
      >
        <div className="app-import">
          <p className="app-import-lede">
            Each row is upserted: matched by <strong>appId</strong> first, then by{' '}
            <strong>name</strong>, and inserted when neither matches. Organizations and
            sub-organizations named in a row are created if they don't exist yet. Columns left out
            of the file are left untouched on the applications it updates.
          </p>
          <p className="app-import-lede">
            List columns hold several entries separated by <code>;</code>, with the parts of one
            entry separated by <code>|</code> — technologies are plain names
            (<code>Java;React</code>), addresses are <code>address|title</code> (the title is optional; the first entry is the
            primary), and stakeholders are <code>name|email|role</code>. A filled-in list cell replaces the whole list.
          </p>
          <p className="app-import-lede">
            <strong>remediationOwner</strong> names an internal user by email, username or full
            name. Application custom fields go in columns named <code>field:</code> followed by
            the field's variable name, e.g. <code>field:tier</code>.
          </p>
          {importFormats.length > 0 && (
            <p className="app-import-lede">
              Also accepted as exported, detected from the file's header:{' '}
              <strong>{importFormats.join(', ')}</strong>.
            </p>
          )}

          <Button variant="secondary" icon={Download} onClick={handleDownloadTemplate}>
            Download Template
          </Button>

          <FormGroup>
            <FormLabel>CSV file</FormLabel>
            <input
              type="file"
              accept=".csv,text/csv"
              className="app-import-file"
              onChange={(e) => {
                setImportFile(e.target.files?.[0] ?? null);
                setImportResult(null);
                setImportError('');
              }}
            />
          </FormGroup>

          {importError && <div className="error-message">{importError}</div>}

          {importResult && (
            <div className="app-import-result">
              <div className="app-import-counts">
                <Badge variant="success">{importResult.created} created</Badge>
                <Badge variant="info">{importResult.updated} updated</Badge>
                {(importResult.retired ?? 0) > 0 && (
                  <Badge variant="info">{importResult.retired} decommissioned</Badge>
                )}
                <Badge variant={importResult.failed ? 'danger' : 'info'}>
                  {importResult.failed} failed
                </Badge>
                {(importResult.skipped ?? 0) > 0 && (
                  <Badge variant="warning">{importResult.skipped} skipped</Badge>
                )}
                <span className="text-muted">of {importResult.processed} rows</span>
              </div>

              {importResult.format && (
                <p className="text-sm">Read as: {importResult.format}</p>
              )}

              {importResult.createdOrganizations.length > 0 && (
                <p className="text-sm">
                  New organizations: {importResult.createdOrganizations.join(', ')}
                </p>
              )}
              {importResult.createdSubOrganizations.length > 0 && (
                <p className="text-sm">
                  New sub-organizations: {importResult.createdSubOrganizations.join(', ')}
                </p>
              )}
              {importResult.createdInternalUsers.length > 0 && (
                <p className="text-sm">
                  New internal users: {importResult.createdInternalUsers.join(', ')}
                </p>
              )}
              {importResult.createdExternalUsers.length > 0 && (
                <p className="text-sm">
                  New external users: {importResult.createdExternalUsers.join(', ')}
                </p>
              )}

              {importResult.errors.length > 0 && (
                <table className="app-import-errors">
                  <thead>
                    <tr><th>Line</th><th>Row</th><th>Problem</th></tr>
                  </thead>
                  <tbody>
                    {importResult.errors.map((e) => (
                      <tr key={`${e.line}-${e.message}`}>
                        <td>{e.line}</td>
                        <td>{e.identifier || '—'}</td>
                        <td>{e.message}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}

              {importResult.warnings?.length > 0 && (
                <>
                  <p className="text-sm">Applied, with something left out:</p>
                  <table className="app-import-errors">
                    <thead>
                      <tr><th>Line</th><th>Row</th><th>Note</th></tr>
                    </thead>
                    <tbody>
                      {importResult.warnings.map((w) => (
                        <tr key={`${w.line}-${w.message}`}>
                          <td>{w.line}</td>
                          <td>{w.identifier || '—'}</td>
                          <td>{w.message}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </>
              )}
            </div>
          )}
        </div>
      </Modal>

      <ConfirmDialog
        isOpen={!!importPlan}
        onClose={() => setImportPlan(null)}
        onConfirm={confirmImportPlan}
        title="Confirm status changes"
        confirmText={importPlan?.decommissions.every((d) => d.action === 'RESTORE') ? 'Sync' : 'Sync and decommission'}
        variant="warning"
        size="xl"
        contentAlign="start"
        isLoading={importing}
        confirmDisabled={!!importPlan?.refusal}
        message={importPlan && (
          <div className="app-import-plan">
            {importPlan.refusal && (
              <div className="app-import-refusal">
                <div className="app-import-refusal-alert" role="alert">
                  <AlertTriangle size={20} className="app-import-refusal-icon" aria-hidden="true" />
                  <div>{importPlan.refusal.message}</div>
                </div>
                {importPlan.refusal.applications.length > 0 && (
                  <>
                    <div className="app-import-plan-count">{countLabel(importPlan.refusal.applications.length)}</div>
                    <div className="app-import-plan-wrap" tabIndex={0} role="region"
                         aria-label="Applications named by the refusal">
                      <table className="app-import-plan-table">
                        <thead>
                          <tr><th>Name</th><th>App ID</th><th>Organization</th></tr>
                        </thead>
                        <tbody>
                          {importPlan.refusal.applications.map((a, i) => (
                            <tr key={`${i}-${a.applicationId || a.appId || a.name}`}>
                              <td className="app-import-plan-name">{a.name}</td>
                              <td className="app-import-plan-nowrap">{a.appId || '—'}</td>
                              <td>{a.organization || '—'}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  </>
                )}
                {importPlan.refusal.overridable && (
                  <label className="app-import-refusal-override">
                    <input
                      type="checkbox"
                      checked={acknowledgeRetired}
                      disabled={importing}
                      onChange={(e) => toggleAcknowledgeRetired(e.target.checked)}
                    />{' '}
                    {importPlan.refusal.overrideLabel || 'Apply anyway'}
                  </label>
                )}
              </div>
            )}
            {importPlan.note && <p>{importPlan.note}</p>}
            {importPlan.decommissions.length > 0 && (
              <p>
                {importPlan.decommissions.some((d) => d.action === 'DECOMMISSION')
                  ? 'The following applications will be marked as decommissioned.'
                  : 'The following applications will be restored.'}
              </p>
            )}
            {importPlan.decommissions.length > 0 && (
              <>
                <div className="app-import-plan-count">{countLabel(importPlan.decommissions.length)}</div>
                <div className="app-import-plan-wrap" tabIndex={0} role="region"
                     aria-label="Status changes to confirm">
                  <table className="app-import-plan-table">
                    <thead>
                      <tr><th>Name</th><th>App ID</th><th>Action</th><th>Status in file</th><th>Status in Faction</th></tr>
                    </thead>
                    <tbody>
                      {importPlan.decommissions.map((d, i) => (
                        <tr key={`${i}-${d.applicationId || d.appId || d.name}-${d.action}`}>
                          <td className="app-import-plan-name">
                            {d.name}
                            {d.hint && <div className="text-muted text-sm">{d.hint}</div>}
                          </td>
                          <td className="app-import-plan-nowrap">{d.appId || '—'}</td>
                          <td className="app-import-plan-nowrap">{d.action === 'RESTORE' ? 'Restore' : 'Decommission'}</td>
                          <td>{d.fileStatus || '—'}</td>
                          <td>{applicationStatusLabel(d.factionStatus) || '—'}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </>
            )}
          </div>
        )}
      />

      <Modal
        isOpen={showModal}
        onClose={() => setShowModal(false)}
        title="Create Application"
        size="lg"
        closeOnOverlayClick={false}
      >
        <form onSubmit={handleSubmit} className="application-form">
          {error && <div className="error-message">{error}</div>}

          {/* Basic Information */}
          <div className="form-section">
            <h3 className="form-section-title">Basic Information</h3>
            <FormRow columns={2}>
              <FormGroup>
                <FormLabel required>Name</FormLabel>
                <Input
                  placeholder="Application Name"
                  value={formData.name}
                  onChange={(e) => setFormData({ ...formData, name: e.target.value })}
                  required
                />
              </FormGroup>
              <FormGroup>
                <FormLabel>
                  App ID <small className="text-muted">(optional)</small>
                </FormLabel>
                <Input
                  placeholder="e.g., ASMT-5"
                  value={formData.appId || ''}
                  onChange={(e) => setFormData({ ...formData, appId: e.target.value })}
                />
              </FormGroup>
              <FormGroup>
                <FormLabel>Status</FormLabel>
                <Select
                  value={formData.status}
                  onChange={(e) => setFormData({ ...formData, status: e.target.value as ApplicationStatus })}
                >
                  <option value="PRODUCTION">Production</option>
                  <option value="DEVELOPMENT">Development</option>
                  <option value="STAGING">Staging</option>
                  <option value="TESTING">Testing</option>
                  <option value="DECOMMISSIONED">Decommissioned</option>
                  <option value="PLANNED">Planned</option>
                </Select>
              </FormGroup>
            </FormRow>
            <FormRow columns={2}>
              <FormGroup>
                <FormLabel>{organizationSingular}</FormLabel>
                <Select
                  value={formData.organizationId}
                  onChange={(e) => setFormData({ ...formData, organizationId: e.target.value })}
                >
                  <option value="">None</option>
                  {organizations.map((org) => (
                    <option key={org.id} value={org.id}>
                      {org.name}
                    </option>
                  ))}
                </Select>
              </FormGroup>
              <FormGroup>
                <FormLabel>Region</FormLabel>
                <Select
                  value={formData.region}
                  onChange={(e) => setFormData({ ...formData, region: e.target.value })}
                >
                  {regions.length === 0 && (
                    <option value="Global">Global</option>
                  )}
                  {regions.map((r) => (
                    <option key={r} value={r}>{r}</option>
                  ))}
                </Select>
              </FormGroup>
            </FormRow>
            <FormGroup>
              <FormLabel>Application Owner</FormLabel>
              <FormRow columns={2}>
                <Input
                  placeholder="Full Name"
                  value={appOwner.fullName}
                  onChange={(e) => setAppOwner({ ...appOwner, fullName: e.target.value })}
                />
                <Input
                  type="email"
                  placeholder="Email"
                  value={appOwner.email}
                  onChange={(e) => setAppOwner({ ...appOwner, email: e.target.value })}
                />
              </FormRow>
            </FormGroup>
            <FormGroup>
              <FormLabel>Description</FormLabel>
              <RichTextEditor
                value={formData.description}
                onChange={(html) => setFormData({ ...formData, description: html })}
              />
            </FormGroup>
          </div>

          {/* URLs */}
          <div className="form-section">
            <h3 className="form-section-title">URLs / Server Names / Host Names</h3>
            <ApplicationUrlsEditor urls={urls} onChange={setUrls} />
          </div>

          {/* Stakeholders */}
          <div className="form-section">
            <h3 className="form-section-title">Stakeholders</h3>
            {stakeholders.map((stakeholder, index) => (
              <div key={index} className="list-item">
                <div className="list-item-content">
                  <div className="font-medium">{stakeholder.name}</div>
                  <div className="text-sm text-muted">
                    <a href={`mailto:${stakeholder.email}`} className="link">
                      {stakeholder.email}
                    </a>
                    {' - '}{stakeholder.role}
                  </div>
                </div>
                <IconButton
                  icon={X}
                  onClick={() => handleRemoveStakeholder(index)}
                  variant="delete"
                  title="Remove"
                />
              </div>
            ))}
            <div className="technology-input-group">
              <Input
                placeholder="Full Name"
                value={newStakeholder.name}
                onChange={(e) => setNewStakeholder({ ...newStakeholder, name: e.target.value })}
              />
              <Input
                type="email"
                placeholder="Email"
                value={newStakeholder.email}
                onChange={(e) => setNewStakeholder({ ...newStakeholder, email: e.target.value })}
              />
              <Input
                placeholder="Role"
                value={newStakeholder.role}
                onChange={(e) => setNewStakeholder({ ...newStakeholder, role: e.target.value })}
              />
              <Button type="button" onClick={handleAddStakeholder} size="sm">
                Add
              </Button>
            </div>
          </div>

          {/* Technologies */}
          <div className="form-section">
            <h3 className="form-section-title">Technologies</h3>

            {/* Selected Technologies */}
            {technologies.length > 0 && (
              <div style={{ marginBottom: '1rem' }}>
                <div style={{ fontSize: '0.875rem', fontWeight: 500, marginBottom: '0.5rem' }}>Selected:</div>
                <div className="technology-tags">
                  {technologies.map((tech) => (
                    <div key={tech} className="technology-tag">
                      {tech}
                      <button type="button" onClick={() => handleRemoveTechnology(tech)}>
                        <X size={12} />
                      </button>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* Common Technologies */}
            <div style={{ marginBottom: '1rem' }}>
              <div style={{ fontSize: '0.875rem', fontWeight: 500, marginBottom: '0.5rem' }}>Common Technologies:</div>
              <div className="technology-tags">
                {COMMON_TECHNOLOGIES.map((tech) => (
                  <button
                    key={tech}
                    type="button"
                    onClick={() => handleToggleTechnology(tech)}
                    className={`technology-tag ${technologies.includes(tech) ? 'selected' : 'selectable'}`}
                    style={{ cursor: 'pointer' }}
                  >
                    {tech}
                  </button>
                ))}
              </div>
            </div>

            {/* Custom Technology Input */}
            <div>
              <div style={{ fontSize: '0.875rem', fontWeight: 500, marginBottom: '0.5rem' }}>Add Custom:</div>
              <div className="technology-input-group">
                <Input
                  placeholder="Add custom technology"
                  value={newTechnology}
                  onChange={(e) => setNewTechnology(e.target.value)}
                  onKeyPress={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      handleAddTechnology();
                    }
                  }}
                />
                <Button type="button" onClick={handleAddTechnology} size="sm">
                  Add
                </Button>
              </div>
            </div>
          </div>

          {/* Assessment Information */}
          <div className="form-section">
            <h3 className="form-section-title">Assessment Information</h3>
            <FormRow columns={2}>
              <FormGroup>
                <FormLabel>Application Type</FormLabel>
                <Select
                  value={formData.applicationType}
                  onChange={(e) => setFormData({ ...formData, applicationType: e.target.value })}
                >
                  <option value="">Select type</option>
                  <option value="Web Application">Web Application</option>
                  <option value="Mobile Application">Mobile Application</option>
                  <option value="API">API</option>
                  <option value="Thick Client">Thick Client</option>
                  <option value="Other">Other</option>
                </Select>
              </FormGroup>
              <FormGroup>
                <FormLabel>Assessment Frequency</FormLabel>
                <Select
                  value={formData.assessmentFrequency}
                  onChange={(e) => setFormData({ ...formData, assessmentFrequency: e.target.value })}
                >
                  <option value="">Select frequency</option>
                  <option value="Ad Hoc">Ad Hoc</option>
                  <option value="Yearly">Yearly</option>
                  <option value="Custom">Custom</option>
                </Select>
              </FormGroup>
            </FormRow>
          </div>

          {/* Additional Information */}
          {fieldDefinitions.length > 0 && (
            <div className="form-section">
              <h3 className="form-section-title">Additional Information</h3>
              {(() => {
                const regularFields = fieldDefinitions.filter((f) => f.fieldType !== 'RICH_TEXT');
                const richTextFields = fieldDefinitions.filter((f) => f.fieldType === 'RICH_TEXT');
                return (
                  <>
                    {regularFields.length > 0 && (
                      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, 1fr)', gap: '1rem' }}>
                        {regularFields.map((field) => (
                          <FormGroup key={field.id}>
                            <FormLabel>
                              {field.displayName}
                              {field.required && <span style={{ color: 'var(--color-danger)', marginLeft: 2 }}>*</span>}
                            </FormLabel>
                            {field.fieldType === 'DROPDOWN' ? (
                              <Select
                                value={fieldValues[field.id] || ''}
                                onChange={(e) => setFieldValues({ ...fieldValues, [field.id]: e.target.value })}
                              >
                                <option value="">Select...</option>
                                {(field.dropdownOptions || []).map((opt) => (
                                  <option key={opt} value={opt}>{opt}</option>
                                ))}
                              </Select>
                            ) : (
                              <Input
                                value={fieldValues[field.id] || ''}
                                onChange={(e) => setFieldValues({ ...fieldValues, [field.id]: e.target.value })}
                                placeholder={field.helpText || `Enter ${field.displayName}`}
                              />
                            )}
                            {field.helpText && (
                              <p style={{ fontSize: '0.8125rem', color: 'var(--color-text-muted)', marginTop: '0.25rem' }}>
                                {field.helpText}
                              </p>
                            )}
                          </FormGroup>
                        ))}
                      </div>
                    )}
                    {richTextFields.map((field) => (
                      <FormGroup key={field.id}>
                        <FormLabel>
                          {field.displayName}
                          {field.required && <span style={{ color: 'var(--color-danger)', marginLeft: 2 }}>*</span>}
                        </FormLabel>
                        <RichTextEditor
                          value={fieldValues[field.id] || ''}
                          onChange={(val) => setFieldValues({ ...fieldValues, [field.id]: val })}
                        />
                      </FormGroup>
                    ))}
                  </>
                );
              })()}
            </div>
          )}

          <div className="modal-actions">
            <Button type="button" variant="secondary" onClick={() => setShowModal(false)}>
              Cancel
            </Button>
            <Button type="submit">Create</Button>
          </div>
        </form>
      </Modal>
    </Page>
  );
}
