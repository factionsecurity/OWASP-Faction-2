/**
 * The open source edition's stand-in for the paid overlay.
 *
 * <p>Vite aliases `@enterprise` here when `FACTION_EDITION=community`, so the open source
 * build resolves the same imports without shipping a line of enterprise source. This file
 * is the whole of what the public repo contains in place of `src/enterprise/`.
 *
 * <p>These render nothing on purpose. Every call site is already wrapped in
 * `<PaidFeature>`, which shows the upgrade panel and never renders its children when the
 * feature is unavailable — so a stub that drew its own placeholder would be a second,
 * inconsistent version of that screen. Returning null keeps one upgrade experience.
 */
import { forwardRef } from 'react';
import type { ExtraTab, AiConfigExtraSectionsProps, ApplicationExtraSectionsProps, ApplicationLifecycleBannerProps, StatusChangeConfirm, AssessmentPrefillActionProps, AssessorTimelineProps, AvailabilityProfileCardProps, DelegatedAiActionProps, UserFieldValuesSectionHandle, UserFieldValuesSectionProps } from '../types';

const Unavailable = () => null;

/** A banner across the top of every signed-in page; none here. */
export const LayoutBanner = Unavailable;
export const SsoConfig = Unavailable;
export const BrandingPage = Unavailable;
export const InboundEmailConfigPage = Unavailable;
export const AiTokenUsageCard = Unavailable;
export const McpServerConfigCard = Unavailable;
export const McpLogTab = Unavailable;
export const McpConnectCard = Unavailable;
/** No outside source to pre-fill the scheduling form from, so no button in its action bar. */
export const AssessmentPrefillAction: (props: AssessmentPrefillActionProps) => null = () => null;
/** Engagements' By User view; the call site shows the not-in-this-edition panel instead. */
export const AssessorTimeline: (props: AssessorTimelineProps) => null = () => null;
/** The profile's availability card and the admin page; call sites wrap them in PaidFeature or a feature check. */
export const AvailabilityProfileCard: (props: AvailabilityProfileCardProps) => null = () => null;
export const AvailabilityAdminPage = Unavailable;
/** User custom fields: the admin page and the per-user values section on the Users form. */
export const UserConfigPage = Unavailable;
export const UserFieldValuesSection = forwardRef<UserFieldValuesSectionHandle, UserFieldValuesSectionProps>(() => null);
/** Controls for a delegated AI provider failure; the call site always shows the message itself. */
export const DelegatedAiAction: (props: DelegatedAiActionProps) => null = () => null;
/** Profile card for connecting the user's own account to a delegated AI provider. */
export const DelegatedAiProfileCard = Unavailable;
/** Extra sections below an application's URLs; empty here. */
export const ApplicationExtraSections: (props: ApplicationExtraSectionsProps) => null = () => null;
export type { ApplicationExtraSectionsProps };
/** Extra sections on the AI configuration page, after Web Search; empty here. */
export const AiConfigExtraSections: (props: AiConfigExtraSectionsProps) => null = () => null;
export type { AiConfigExtraSectionsProps };
/** Banner on an application or assessment page saying the application is decommissioned; none here. */
export const ApplicationLifecycleBanner: (props: ApplicationLifecycleBannerProps) => null = () => null;
/** Extra tabs on the Applications page and on Assessment Config, after their own; none here. */
export const useApplicationsExtraTabs = (): ExtraTab[] => [];
export const useAssessmentConfigExtraTabs = (): ExtraTab[] => [];
export type { ExtraTab };
/** Confirmation before an application's status changes; this edition has no lifecycle rules, so always yes. */
export const useStatusChangeConfirm = (): StatusChangeConfirm => async () => true;
