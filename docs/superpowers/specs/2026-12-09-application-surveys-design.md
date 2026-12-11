# Application Surveys — Design

Date: 2026-12-09
Status: Approved approach (A); awaiting doc review

## Intent

Surveys are mostly for **scoping**: application owners write down things like URLs, tech
stack and environment details that the pen testing team needs to plan an assessment.

Today a survey belongs to one **assessment**. Every assessment creates a blank copy, so owners
answer the same questions from scratch each time. The answers are spread across many assessments,
and nothing gives a current picture of an application.

From now on, a survey belongs to the **application**:

- An application has **one living set of answers** for each survey template assigned to it.
- Each new assessment that uses that template **reopens** the survey. The owners review the
  answers, update anything out of date, and mark it complete again.
- When the questions need to change, an admin creates a **new template** (for example, "Web
  Scoping v2"), and that is a new survey the owners fill out. Templates are not versioned. A "v2"
  is just a brand-new template with a new name.
- The **scheduler** (the person setting up the assessment) can open the survey from the
  assessment, see whether the owners have confirmed it for this assessment, and see which answers
  changed. They then copy relevant details (scope, URLs) into the assessment by hand. That
  copying is not automated.
- **Pen testers can search survey answers** from global search. During an incident the AppSec
  team needs to find, for example, every application whose survey says it runs Struts.

## Goals

1. An application can have **many surveys**, one for each template it has been assigned, and each
   survey holds a single set of answers. For example, a web app assessment might use a "Web App
   Scoping" template and an automated scan assessment a "Scan Targets" template; the application
   then has two surveys, each reopened only by the assessments that use its template.
2. Assigning a template to an assessment automatically reopens the application's existing survey
   for that template, or creates one if the application has never had it.
3. An assessment can request several surveys (several templates) at once. Each one is reopened or
   created on its own and tracks its own confirmation for that assessment.
4. Each assessment shows, for each of its surveys, whether the owners have confirmed it **for this
   assessment** (who confirmed it, and when). The survey opens from there.
5. Answers that changed since the last confirmation are marked.
6. The application page has a **Surveys** table listing every survey the application has had.
   Owners and staff see the same table.
7. Global search has a **Surveys** group that matches answer text, and the Applications list can
   filter by survey answers, so "see all" returns every matching application.

## Non-goals

- **Audit history of answers.** There is no per-assessment snapshot and no edit log. The only
  history kept is the last confirmed value of each answer, which drives the "changed" marker.
- **Template versioning.** "v2" is a separate template, named by hand, and the system treats it
  as unrelated to v1.
- **Automatically copying survey answers** into assessment fields (scope, URLs). The scheduler
  does that by hand.
- **Auto-assigning templates by assessment type.** The scheduler picks the template on the
  assessment, as today.

## Anti-goals (would be a failure even if it technically works)

- Owners re-entering answers that have not changed.
- Several diverging copies of "the" answers for the same application and template.
- The scheduler being unable to tell whether a survey was confirmed for *their* assessment, as
  opposed to some earlier one.
- Search showing applications or answers the person could not already see on the Applications
  list.

## Current state (what exists today)

- `AssessmentSurvey` (table `assessment_surveys`) has `assessmentId`, `templateId`,
  `templateName`, `status` (`INCOMPLETE`/`COMPLETE`), `responses` (a JSON list of
  `SurveyResponse`, a copy of each question plus its `answer`), and `completedBy`/`completedAt`.
- `AssessmentSurveyController` is at `/api/v1/assessments/{assessmentId}/surveys` (GET, POST,
  PUT `/{surveyId}`, DELETE). The PUT accepts `SURVEYS_COMPLETE` (application owners) as well as
  assessment-edit permissions. Access goes through `AccessScopeService.checkAssessmentAccess`.
- `AssessmentSurveyService.addToAssessment` copies the template's questions with blank answers
  and posts a "**Survey assigned**" system comment in the application chat. That comment
  deep-links to `/applications?tab=assessments&assessment=…&survey=…`. Completing a survey posts
  "**Survey completed**".
- `SurveyTemplate` has a name, a JSON list of questions, and an `active` flag. Edits rewrite it
  in place. Field types are `TEXTAREA`, `DROPDOWN` and `YES_NO`.
- Frontend:
  - `CreateAssessment.tsx` adds and removes surveys. In create mode it queues template ids and
    attaches them after the assessment is saved.
  - `SurveyDrawer.tsx` fills a survey in.
  - `ApplicationEdit.tsx` (the application page) and `ApplicationsAssessmentsTab.tsx` each show a
    per-assessment "Surveys" column.
  - The Assessments tab has an "Open Surveys" filter, backed by
    `AssessmentSurveyRepository.findAssessmentIdsWithStatusNot`.
- `GlobalSearchService` runs one scoped search per kind of record (vulnerabilities, assessments,
  applications, users, assessment types). It is staff only, shows 5 results per group by default
  (10 at most), and `GlobalSearch.tsx` shows "See all N in …", which links to the list page.
- Enterprise does not reference surveys, so this change lives entirely in `core`.

## Approaches considered

- **A — Application-owned survey plus a per-assessment request link (chosen).** A new
  `application_surveys` table holds one row per application and template with the single set of
  answers. A link table records each assessment's request and whether it was confirmed. This is
  the only approach that gives each assessment a reliable "confirmed for me" without duplicating
  answers. It is the most work.
- **B — Keep per-assessment surveys, pre-filled from the previous one.** This is the least
  change, but it keeps one copy of the answers per assessment, and the copies drift. Rejected:
  it fails the "one set of answers" goal.
- **C — Application-owned survey with a single "open for assessment X" pointer.** Simpler than A,
  but earlier assessments lose their "confirmed" status once the survey is reopened, and
  overlapping assessments overwrite each other's pointer. Rejected.

## Design

### Data model

**`ApplicationSurvey`** (new table `application_surveys`)

| Field | Notes |
|---|---|
| `id` | UUID |
| `applicationId` | indexed |
| `templateId`, `templateName` | `templateName` is copied at creation, as today |
| `status` | `SurveyStatus` (`INCOMPLETE` / `COMPLETE`) |
| `responses` | JSON list of `SurveyResponse` (the existing class), plus a new `previousAnswer` field |
| `completedBy`, `completedAt` | the last confirmation |
| `reopenedAt` | when it was last reopened (null if it has never been reopened) |
| `createdBy`, `lastUpdatedBy`, `createdAt`, `updatedAt` | |

Unique constraint on `(applicationId, templateId)`. That limits one *survey per template* on an
application, not one survey per application: an application has as many surveys as templates it
has been assigned.

**`AssessmentSurveyRequest`** (new table `assessment_survey_requests`): an assessment asking
for a survey to be reviewed.

| Field | Notes |
|---|---|
| `id` | UUID |
| `assessmentId` | indexed |
| `applicationSurveyId` | indexed |
| `requestedBy`, `requestedAt` | |
| `confirmedBy`, `confirmedAt` | null until the owners mark the survey complete while this request is open |

Unique constraint on `(assessmentId, applicationSurveyId)`.

`SurveyResponse` gains `previousAnswer` (String, nullable): the answer as of the last time the
survey was confirmed. The survey gains `baselineSet` (boolean, default false), which is set when
a reopen copies answers into `previousAnswer`. An answer is **changed** when `baselineSet &&
!Objects.equals(blankToNull(answer), blankToNull(previousAnswer))`. That means a question that
was blank at the last confirmation and is filled in now counts as changed. A survey that has
never been reopened has no markers. *(My call.)*

The markers **stay after the owners confirm** and only reset at the next reopen. That lets the
scheduler open a confirmed survey and see what changed in this cycle. *(My call.)*

The survey also keeps `previousCompletedBy`/`previousCompletedAt`, set on reopen from the
completion being cleared. The "restore completion" rules below use them.

### Behaviour

**Assigning a template to an assessment** (scheduler, in the assessment form):

1. Find the `ApplicationSurvey` for (assessment's application, template).
   - **None:** create it with blank answers copied from the template's questions, status
     `INCOMPLETE`. Post the chat message "**Survey assigned**: '<template>' was added to
     assessment '<name>' by {actor}. [Complete the survey](…)".
   - **Exists and `COMPLETE`:** reopen it. Set status to `INCOMPLETE`, set `reopenedAt`, clear
     `completedBy`/`completedAt`, and copy each `answer` into `previousAnswer`. Post "**Survey
     review requested**: '<template>' needs review for assessment '<name>'. Please confirm the
     answers are still accurate. [Review the survey](…)".
   - **Exists and already `INCOMPLETE`** (still open from another assessment, or never
     completed): leave the answers and the `previousAnswer` baseline alone. Post the same
     review-requested message.
2. Create an `AssessmentSurveyRequest` (an idempotent no-op if this assessment already has one
   for this survey).

The template's *current* questions are **not** merged into an existing survey. The questions were
fixed when the survey was created, which matches "a change to the questions is a new template".
*(My call.)*

**Owners answering and completing:**

- Owners and staff edit answers while the survey is `INCOMPLETE`.
- "Mark complete" sets the survey to `COMPLETE` with `completedBy`/`completedAt`, and stamps
  `confirmedBy`/`confirmedAt` on **every open request** for this survey. Overlapping assessments
  are therefore satisfied by one confirmation. It posts "**Survey completed**: '<template>' was
  confirmed by {actor}", naming the assessment(s) whose requests it closed.
- "Mark incomplete" on a completed survey, so an owner can fix something, is kept from today. It
  does not create requests or reset the `previousAnswer` baseline. Requests that were already
  confirmed stay confirmed. *(My call.)*

**Removing a survey from an assessment** deletes only that assessment's request. The
application's survey and its answers stay. If no other open request remains **and** no answer
has changed since it was reopened, restore it to `COMPLETE` with its previous
`completedBy`/`completedAt`. Otherwise leave it open. *(My call: this avoids a survey stuck open
with nothing asking for it.)* This uses `previousCompletedBy/At`.

**Deleting a survey from the application:** staff with application edit permission can do it,
through a `ConfirmDialog` with `variant="danger"`. It deletes the survey and its requests.
*(My call.)*

**Soft-deleted assessments:** their requests are ignored everywhere (status, open-survey filter,
confirmation messages). Deleting an assessment applies the same rule as removing a survey from
it: if no other open request remains and nothing has changed, the survey goes back to complete.
*(My call.)*

**An assessment moved to another application** (`updateAssessment` can change `applicationId`):
its requests on the old application's surveys are removed using the remove rule. Then assign
runs for the same templates against the new application, which reopens or creates those surveys
and posts the usual chat messages there. *(My call.)*

### API

The existing assessment endpoints keep their paths so the assessment form changes little. The
answers move to application endpoints.

- `GET /api/v1/assessments/{assessmentId}/surveys` returns this assessment's requests, each
  joined to its application survey: `{ requestId, applicationSurveyId, templateName, surveyStatus,
  requestedAt/By, confirmedAt/By, changedCount }`. Access: `checkAssessmentAccess`.
- `POST /api/v1/assessments/{assessmentId}/surveys` with `{ templateId }` runs the assign
  behaviour above. Same permissions as today.
- `DELETE /api/v1/assessments/{assessmentId}/surveys/{requestId}` runs the remove behaviour
  above.
- `GET /api/v1/applications/{applicationId}/surveys` lists the application's surveys: template,
  status, last confirmed by/at, latest requesting assessment, and changed count.
  Access: `checkApplicationAccess`.
- `GET /api/v1/applications/{applicationId}/surveys/{surveyId}` returns the full survey with
  responses and `previousAnswer`, plus its requests with assessment names.
- `PUT /api/v1/applications/{applicationId}/surveys/{surveyId}` with `{ responses?, complete? }`.
  Permissions follow the **access rules** below.
- `DELETE /api/v1/applications/{applicationId}/surveys/{surveyId}` (application edit permission).
- The old `PUT /api/v1/assessments/{id}/surveys/{surveyId}` is removed. The frontend is the only
  client.

### Access rules (decided)

- **Read** (application survey GET endpoints, the application page's Surveys table, search): any
  caller who passes `checkApplicationAccess` for the application. For staff that means everyone
  who can see the application, which is what incident search needs. External users stay limited
  to their own applications.
- **Edit answers / mark complete or incomplete** (PUT):
  - **Application owners and client users** with `SURVEYS_COMPLETE` who pass
    `checkApplicationAccess` can edit at any time.
  - **Staff** can edit only when the survey has at least one **open** (unconfirmed) request from a
    non-deleted assessment that they pass `checkAssessmentEditAccess` for. A tester on an
    unrelated assessment cannot change another application's answers. This keeps today's
    behaviour, where a survey followed assessment scope.
  - Super admins can always edit.
- **Assign / remove on an assessment**: unchanged (assessment edit permissions plus
  `checkAssessmentEditAccess`).
- **Delete a survey from the application**: staff with application edit permission.
- The frontend shows the drawer read-only when the caller can't edit. The survey DTO carries a
  `canEdit` flag computed by the server, so the client doesn't duplicate the rule.

### Search

**Global search, new group `surveys`** (`GlobalSearchService`), shown to callers who pass the
existing `APPLICATION_READ` check:

- Matches the query case-insensitively against each response's `answer`, across **all** of the
  application's surveys, including those on inactive templates. Question text is **not**
  matched, because that would hit every application that has the template.
- Scoped to the applications the caller can see on the Applications list. Reuse that list's
  scoping, the way the other groups do.
- One item **per application**. The application can match in several surveys, but it appears
  once.
  - `id` = applicationId
  - `title` = application name
  - `subtitle` = "<template name> · <question>: <snippet around the match>"
  - `badge` = "Retired" when the matched survey's template is inactive
  - `total` = the number of distinct matching applications
- Snippet: plain text (strip any HTML), about 80 characters around the first match.
- Clicking an item opens the application page scrolled to its Surveys table.

**Applications list:** a new `surveyText` filter. The list API takes a `surveyText` parameter
that limits results to applications with a matching answer, using the same matching rules. In
the UI it's a "Survey answers contain…" field among the existing filters. The group's "See all"
opens `/applications?surveyText=<query>`, prefilled.

Implementation note: `responses` is JSON. Match with
`EXISTS (SELECT 1 FROM jsonb_array_elements(responses) r WHERE r->>'answer' ILIKE '%' || :q || '%')`,
escaping `%` and `_` in the query. At expected data sizes (hundreds or thousands of surveys) no
special index is needed. A trigram index can come later if it gets slow. *(My call.)*

### Frontend

- **Application page (`ApplicationEdit.tsx`):** a new **Surveys** section with a `DataTable`:
  - Columns: Template, Status (Open / Complete), Changed (count, if any), Last confirmed
    (by · date), Last requested by (assessment name).
  - Actions: open, and delete (staff only, through `ConfirmDialog`).
  - Every survey the application has ever had appears here.
  - The per-assessment "Surveys" column on this page is replaced: it now shows that assessment's
    request status.
- **`SurveyDrawer.tsx`:** reworked to open one application survey by id.
  - Changed answers get a "Changed" marker that shows the previous answer.
  - When opened from an assessment, a header line shows "Requested for <assessment> · Waiting on
    owner" or "· Confirmed by X on <date>".
  - Mark complete / incomplete as today.
- **Assessment form (`CreateAssessment.tsx`):** the survey section lists this assessment's
  requests with template, status for this assessment ("Waiting on owner" / "Confirmed by X on
  date"), changed count, and Open / Remove. Adding a template calls POST (reopen or create).
  Queueing in create mode is unchanged.
- **Assessments tab (`ApplicationsAssessmentsTab.tsx`):**
  - The Surveys column counts this assessment's unconfirmed requests.
  - "Open Surveys" means "has at least one unconfirmed request".
  - The old chat deep link (`?assessment=&survey=`) still opens that assessment's surveys. An
    unknown `survey` id is ignored.
- **New chat deep links** point to `/applications/<appId>/edit?survey=<applicationSurveyId>`,
  which opens the drawer. The chat icon map (`ApplicationEdit.tsx` ~line 109) gets an entry for
  "**Survey review requested**".
- **Global search (`GlobalSearch.tsx`):** a `surveys` group type with a label, an icon, item
  navigation and `listPath` = `/applications?surveyText=`.
- Every new or changed routed page keeps using `Page`. Deletes use `ConfirmDialog`. There are no
  rich-text fields here.

### Migration

The answers move from `assessment_surveys` into `application_surveys`. Flyway runs before
Hibernate creates new tables, so the migration has to **create both new tables itself**
(`CREATE TABLE IF NOT EXISTS`, matching the entities) and then copy the data. The whole thing is
guarded by `IF EXISTS (assessment_surveys)` and timestamp-versioned
(`V<yyyyMMddHHmmss>__application_surveys.sql`), per CLAUDE.md.

- For each (application of a non-deleted assessment, templateId) group of `assessment_surveys`
  rows: create one `application_surveys` row from the **most recently updated** row (its
  responses, status, completedBy/At and templateName). Use that row's id as the new survey's id.
  `previousAnswer` starts empty and `baselineSet` is false. If the newest row is INCOMPLETE but an
  older row in the group is COMPLETE, set `previousCompletedBy/At` from the newest COMPLETE row,
  so the restore rule has a completion to restore.
- Each old row becomes an `assessment_survey_requests` row for its assessment. If the old row was
  `COMPLETE`, set `confirmedAt/By` from its `completedAt/By`. Otherwise leave it unconfirmed.
- Keep `assessment_surveys` for one release as a fallback, but unmapped. Remove the
  `AssessmentSurvey` entity. Dropping the table is a later migration.
- Assessments whose `applicationId` is null (if any can exist) are skipped and logged.

### Tests (per CLAUDE.md, every backend change needs one)

- Service tests:
  - moving an assessment to another application moves its requests;
  - deleting an assessment restores completion;
  - assign creates a new survey;
  - assign reopens a completed survey and sets the baseline;
  - assign on an already-open survey doesn't reset the baseline;
  - two assessments are both confirmed by one completion;
  - remove restores completion when nothing changed, and leaves the survey open when something
    did;
  - changed count;
  - delete cascades to requests.
- Access tests: a staff member with edit rights on an assessment that has an open request can
  edit; the same staff member without an open request, or on an unrelated assessment, gets 403
  but can still read; an app owner with `survey:complete` can read and update surveys on their own
  application and gets 403/404 on others; an external user cannot use global search.
- Search tests:
  - an answer match returns the application once;
  - a question-text-only match returns nothing;
  - out-of-scope applications are excluded;
  - an inactive template gives the "Retired" badge;
  - `surveyText` filters the Applications list;
  - `%`/`_` in the query are escaped.
- The migration's SQL is checked by a test that seeds `assessment_surveys` rows and runs the
  migration's copy logic. The builder chooses whether that's a dedicated Flyway test or the same
  SQL run in a test, given that the test profile uses `create-drop`.

## Left to the builder

- Exact DTO shapes and field names, and whether to rename `AssessmentSurveyService`.
- Snippet extraction details, and whether to cap per-group query cost beyond the existing limits.
- Visual details of the Surveys table and the drawer's "Changed" marker, within existing styles.

## Scheduling page survey status

Schedulers see on the Scheduling page (`/scheduling`) which assessments are still waiting on
application owners to confirm a survey, and can filter to them.

- **Status per assessment**, from its `AssessmentSurveyRequest` rows (requests whose survey no
  longer exists are ignored): `WAITING` when at least one request is unconfirmed, `CONFIRMED`
  when it has requests and all are confirmed, `null` when it has none. `AssessmentDto` carries
  `surveyStatus`, `surveyRequestCount` and `surveyWaitingCount`. The paged list, the calendar
  endpoint and the single-assessment read fill them with one grouped query per list.
- **Filter:** `GET /api/v1/assessments?surveyStatus=waiting|confirmed` (case-insensitive; any
  other value is a 400). `waiting` is the same set as `openSurveys=true`, which still works.
  Given both, they intersect.
- **Counts:** `GET /api/v1/assessments/metrics` returns `surveyWaitingCount` and
  `surveyConfirmedCount`, scoped like `pastDueCount` (caller's scope, organization and type
  filter; deleted assessments excluded).
- **UI:** "Survey waiting" and "Survey confirmed" pills sit beside "Past Due". They toggle like
  Past Due and exclude each other; "Total" clears them. They apply to all three views: the list
  sends `surveyStatus`, and the Calendar and By User views filter on `surveyStatus` client-side.
  The list has a "Survey" column after "Status": an amber "Waiting on owner" badge (with
  "· N of M" when there is more than one request), a green "Confirmed" badge, or a muted "—".
  The badge links to `/scheduling/edit/:id#surveys`, which scrolls to the form's Surveys section.

- **Completed assessments are never "Survey waiting"** (decided 2026-12-11): like Past Due, the pill's count and filter leave out assessments in their workflow's completed status. Their row still shows its own badge.

## Importing existing questionnaires (added 2026-12-11)

**Why:** the team has hundreds of scoping questionnaires from the old system, exported to a
spreadsheet (one row per questionnaire, one column per question). They need them in Faction as
each application's survey. The import must be re-runnable: they will fix the spreadsheet and run it
again.

**Approach (decided):** a Python script in the enterprise repo reads the spreadsheet and calls one new
admin API endpoint per application. Writing straight to the database was ruled out (the user asked
for the API); an upload screen was not asked for.

**Spreadsheet rules (decided):**
- A title column names the template (e.g. "Scoping Questionnaire"). An application ID column is
  matched to the application's App ID (`Application.appId`). Neither becomes a question.
- Columns holding calculated scores (named by a configurable heading fragment) are skipped.
- Every other column is a question, in sheet order, including Application, Product Line, Tier
  and Owner (owners use the survey to tell us these changed).
- An application ID that appears more than once: the **last row in the file wins**. The export has no
  date or row ID, so "latest" cannot be known; the user is telling the team.
- " -Not Set-" (any case, trimmed) and blank cells are stored as no answer.

**Endpoint behaviour (decided):**
- Template found by name, case-insensitive. Missing: created, active, every question free text
  (TEXTAREA), in the given order. Found: any question text it lacks (case-insensitive, trimmed) is
  appended as TEXTAREA. Existing questions are never changed.
- Answers are matched to questions by text, case-insensitive and trimmed. The security team may
  later change a question to DROPDOWN or YES_NO; then the answer is matched case-insensitively to
  the options and stored as the option's own spelling. No match: stored blank and reported back as
  a warning. *(My call: blank-plus-warning rather than an invalid option the form cannot show.)*
- Application not found by App ID: 404; the script lists it as skipped. Applications are never
  created by the import.
- New survey: status COMPLETED, completed by "Imported" (or the given name), completed date the
  given date or none. *(My call: no fake date.)*
- Existing survey: answers in the import overwrite; questions not in the import keep their answer.
  If the survey is OPEN (an assessment asked for review), it stays OPEN. If COMPLETED, its existing
  completion stamp is kept unless the import supplies a date.
- Imports set the "previous answer" to the new answer, so they never light up Changed markers,
  and post no chat messages.
- `dryRun=true` validates and reports what would happen (created / updated / warnings) without
  saving anything, including the template.
- Same file twice gives the same result.
