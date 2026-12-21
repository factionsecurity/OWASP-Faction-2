import type { ApplicationStatus } from '../types';

/** How each application status is named on screen. */
export const APPLICATION_STATUS_LABELS: Record<ApplicationStatus, string> = {
  PRODUCTION: 'Production',
  DEVELOPMENT: 'Development',
  STAGING: 'Staging',
  TESTING: 'Testing',
  DECOMMISSIONED: 'Decommissioned',
  PLANNED: 'Planned',
};

/** The display name of a status sent as its enum name; anything unknown is shown as is. */
export function applicationStatusLabel(status: string | null | undefined): string {
  if (!status) return '';
  return APPLICATION_STATUS_LABELS[status as ApplicationStatus] ?? status;
}
