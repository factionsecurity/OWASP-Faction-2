# Application Surveys Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Surveys move from the assessment to the application. An application has one living survey per template, assessments reopen it, and survey answers can be searched.

**Architecture:**
- A new `ApplicationSurvey` entity holds the single set of answers for each (application, template).
- A new `AssessmentSurveyRequest` entity links an assessment to the surveys it asked to be reviewed, and records when each was confirmed.
- One `ApplicationSurveyService` owns every rule: assign/reopen, update/complete, remove, delete, the edit check, and the assessment move/delete hooks.
- The old `AssessmentSurvey` entity, repository and service are removed. A Flyway migration copies their data across.
- Search reuses the Applications list's scoped search with a new `surveyText` filter. The global search group is built on top of that.

**Tech Stack:** Spring Boot 3.5 / JPA (Hibernate 6) / PostgreSQL jsonb / Flyway; JUnit 5 + Mockito + Testcontainers; React + TypeScript (Vite).

**Spec:** `docs/superpowers/specs/2026-12-09-application-surveys-design.md`. Read it first. This plan argues from it.

## Global Constraints

- All work is in the `core` repo, on branch `feature/application-surveys`. Enterprise does not reference surveys.
- Commit with `git commit -s`. Never add `Co-Authored-By` lines (core `CLAUDE.md`).
- Migration file: `backend/src/main/resources/db/migration/V20261209222432__application_surveys.sql`. Timestamp-versioned, idempotent (`IF NOT EXISTS` / `ON CONFLICT DO NOTHING`), and the copy is guarded by `IF EXISTS (assessment_surveys)`.
- Enums keep JPA's default ordinal storage, as `AssessmentSurvey.status` does today: `INCOMPLETE`=0, `COMPLETE`=1.
- Every backend change has a test, and `mvn test` (run from `backend/`) passes before a task is done.
- Frontend: deletes go through `ConfirmDialog` (`variant="danger"`, with an `isLoading` boolean). Never use `window.confirm`. Routed pages stay inside `Page`. Nested sections are not wrapped in `Page`.
- Frontend checks for each task: `npm run build` and `npm run lint` (run from `frontend/`), with zero errors and zero warnings.
- Chat message texts (exact copy):
  - New: `**Survey assigned**: "<template>" was added to assessment "<assessment>" by {actor}. [Complete the survey](<link>)`
  - Reopen: `**Survey review requested**: "<template>" needs review for assessment "<assessment>". Please confirm the answers are still accurate. [Review the survey](<link>)`
  - Completed: `**Survey completed**: "<template>" was confirmed by {actor} for <assessment names, comma-joined, each in quotes>.` When no request was open, drop the ` for …` part.
  - `<link>` = `/applications/<applicationId>/edit?tab=surveys&survey=<applicationSurveyId>`

## Review Focus

1. **Two overlapping assessments on one application, both using the same template.** The second assign must not reset the `previousAnswer` baseline. One "mark complete" confirms both. Tests: Task 2, `assignWhileOpen_keepsBaseline_andOneCompletionConfirmsBoth`.
2. **A pentester on an unrelated assessment tries to edit another application's survey.** Expected: 403 on PUT, 200 on GET. Test: Task 3, `staffWithoutOpenRequest_canReadButNotEdit`.
3. **Search text containing `%` or `_`.** These must match literally, not as wildcards. Test: Task 5, `surveyText_escapesLikeWildcards`.
4. **An owner submits a partly-answered survey, the survey is reopened, and a blank answer gets filled in.** That answer must count as changed. Test: Task 2, `filledBlank_countsAsChanged`.
5. **Migrating several old rows for one application and template where the newest is INCOMPLETE but an older one is COMPLETE.** The result must be one survey, with `previousCompleted*` taken from the newest COMPLETE row, and one request per old row. Test: Task 1, `migration_mergesRowsPerApplicationAndTemplate`.

---

### Task 1: Entities, repositories and migration

**Files:**
- Create: `backend/src/main/java/com/faction/clientportal/model/ApplicationSurvey.java`
- Create: `backend/src/main/java/com/faction/clientportal/model/AssessmentSurveyRequest.java`
- Modify: `backend/src/main/java/com/faction/clientportal/model/SurveyResponse.java` (add `previousAnswer`)
- Create: `backend/src/main/java/com/faction/clientportal/repository/ApplicationSurveyRepository.java`
- Create: `backend/src/main/java/com/faction/clientportal/repository/AssessmentSurveyRequestRepository.java`
- Create: `backend/src/main/resources/db/migration/V20261209222432__application_surveys.sql`
- Test: `backend/src/test/java/com/faction/clientportal/repository/ApplicationSurveyMigrationTest.java`

**Interfaces:**
- Produces:
  - `ApplicationSurvey` (table `application_surveys`, `@Data @Builder`, unique constraint `uq_application_surveys_app_template(application_id, template_id)`, index on `application_id`). Fields: `String id` (UUID), `applicationId`, `templateId`, `templateName`, `SurveyStatus status`, `@JdbcTypeCode(JSON) List<SurveyResponse> responses`, `String completedBy`, `Instant completedAt`, `String previousCompletedBy`, `Instant previousCompletedAt`, `@Builder.Default boolean baselineSet = false`, `Instant reopenedAt`, `createdBy`, `lastUpdatedBy`, `Instant createdAt`, `Instant updatedAt`.
  - `AssessmentSurveyRequest` (table `assessment_survey_requests`, unique `uq_assessment_survey_requests(assessment_id, application_survey_id)`, indexes on both columns). Fields: `id`, `assessmentId`, `applicationSurveyId`, `requestedBy`, `Instant requestedAt`, `confirmedBy`, `Instant confirmedAt`.
  - `SurveyResponse.previousAnswer` (String).
  - `ApplicationSurveyRepository`:
    - `List<ApplicationSurvey> findByApplicationIdOrderByCreatedAtAsc(String applicationId)`
    - `Optional<ApplicationSurvey> findByApplicationIdAndTemplateId(String applicationId, String templateId)`
    - `List<String> findApplicationIdsWithAnswerLike(String pattern)`: native query, `SELECT DISTINCT s.application_id FROM application_surveys s WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(s.responses) r WHERE LOWER(r->>'answer') LIKE :pattern ESCAPE '!')`. The caller passes an already lower-cased pattern escaped with `LikeEscaper`.
    - `List<ApplicationSurvey> findByApplicationIdIn(Collection<String> applicationIds)`
  - `AssessmentSurveyRequestRepository`:
    - `List<AssessmentSurveyRequest> findByAssessmentId(String)`
    - `List<AssessmentSurveyRequest> findByApplicationSurveyId(String)`
    - `List<AssessmentSurveyRequest> findByApplicationSurveyIdAndConfirmedAtIsNull(String)`
    - `Optional<AssessmentSurveyRequest> findByAssessmentIdAndApplicationSurveyId(String, String)`
    - `void deleteByApplicationSurveyId(String)`
    - `@Query("SELECT DISTINCT r.assessmentId FROM AssessmentSurveyRequest r WHERE r.confirmedAt IS NULL") List<String> findAssessmentIdsWithOpenRequests()`

- [ ] **Step 1: Write the failing migration test.** It's a `@SpringBootTest @ActiveProfiles("test")` extending `TestContainersConfig`, using `JdbcTemplate`, and follows `FlywayOverlayMigrationTest`.
  - Setup:
    - `CREATE TABLE IF NOT EXISTS assessment_surveys (id varchar(255) primary key, assessment_id varchar(255), template_id varchar(255), template_name varchar(255), status smallint, responses jsonb, completed_by varchar(255), completed_at timestamp(6) with time zone, created_by varchar(255), last_updated_by varchar(255), created_at timestamp(6) with time zone, updated_at timestamp(6) with time zone)`. That's today's Hibernate shape.
    - Seed through the repositories: one application `app-1`, and assessments `a1` and `a2` on it, both not deleted.
  - Insert three old rows for (`app-1`, `t1`):
    - `old-1`: assessment `a1`, COMPLETE, completed_by `alice`, updated 2026-01-01.
    - `old-2`: assessment `a2`, INCOMPLETE, updated 2026-02-01, answer `"Java"`.
    - `old-3`: assessment `a1`, COMPLETE, completed_by `bob`, updated 2025-12-01.
  - Delete `application_surveys`/`assessment_survey_requests` rows, then run the migration file's contents: `jdbc.execute(new ClassPathResource("db/migration/V20261209222432__application_surveys.sql").getContentAsString(UTF_8))`.

```java
@Test void migration_mergesRowsPerApplicationAndTemplate() {
    ApplicationSurvey s = surveyRepo.findByApplicationIdAndTemplateId("app-1", "t1").orElseThrow();
    assertThat(s.getId()).isEqualTo("old-2");                       // newest row's id
    assertThat(s.getStatus()).isEqualTo(SurveyStatus.INCOMPLETE);
    assertThat(s.getResponses().get(0).getAnswer()).isEqualTo("Java");
    assertThat(s.getPreviousCompletedBy()).isEqualTo("alice");      // newest COMPLETE row
    assertThat(s.isBaselineSet()).isFalse();
    List<AssessmentSurveyRequest> reqs = requestRepo.findByApplicationSurveyId("old-2");
    assertThat(reqs).hasSize(2);   // unique (assessment, survey): a1's two rows collapse to one
    assertThat(reqs).filteredOn(r -> r.getAssessmentId().equals("a1")).singleElement()
        .satisfies(r -> assertThat(r.getConfirmedBy()).isEqualTo("alice")); // newest a1 row
    assertThat(reqs).filteredOn(r -> r.getAssessmentId().equals("a2")).singleElement()
        .satisfies(r -> assertThat(r.getConfirmedAt()).isNull());
}
@Test void migration_isIdempotent() { /* run the script twice → still 1 survey, 2 requests */ }
@Test void migration_skipsDeletedAssessments() { /* old row on an assessment with deleted_at set → no survey, no request */ }
@Test void findApplicationIdsWithAnswerLike_matchesAnswersNotQuestions() {
    // a survey on app-1 with question "Tech stack" and answer "Struts 2"
    assertThat(surveyRepo.findApplicationIdsWithAnswerLike("%struts%")).containsExactly("app-1");
    assertThat(surveyRepo.findApplicationIdsWithAnswerLike("%tech stack%")).isEmpty();
}
```

- [ ] **Step 2: Run it.** `mvn test -Dtest=ApplicationSurveyMigrationTest` (from `backend/`). Expected: compile failure, because the classes don't exist yet.
- [ ] **Step 3: Implement the entities, the repositories and `previousAnswer`.**
- [ ] **Step 4: Write the migration.** It does three things:
  1. `CREATE TABLE IF NOT EXISTS` for both tables, with exactly the columns Hibernate would create from the entities (`varchar(255)`, `smallint` status, `jsonb` responses, `timestamp(6) with time zone`, `boolean baseline_set NOT NULL DEFAULT FALSE`), plus the unique constraints and indexes.
  2. A `DO $$ … IF EXISTS (… table_name = 'assessment_surveys') AND EXISTS (… 'assessments') THEN … END IF; END $$` block. Its first insert chooses one survey per (`assessments.application_id`, `template_id`) among rows whose assessment has `deleted_at IS NULL` and `application_id IS NOT NULL`. It uses `DISTINCT ON (application_id, template_id) ORDER BY application_id, template_id, updated_at DESC NULLS LAST`, takes `previous_completed_by/at` from a correlated subquery for the newest row with `status = 1`, and ends with `ON CONFLICT DO NOTHING`.
  3. A second insert writes one request per (assessment, survey), from that assessment's newest old row. The request id is the old row's id; `confirmed_by/at` come from `completed_by/at` when `status = 1`, and `requested_by/at` from `created_by/at`. It also ends with `ON CONFLICT DO NOTHING`.
- [ ] **Step 5: Run the test.** `mvn test -Dtest=ApplicationSurveyMigrationTest`. Expected: PASS.
- [ ] **Step 6: Commit.** `git add -A backend && git commit -s -m "Application surveys: entities, repositories and data migration"`

---

### Task 2: `ApplicationSurveyService` rules

**Files:**
- Create: `backend/src/main/java/com/faction/clientportal/service/ApplicationSurveyService.java`
- Create: `backend/src/main/java/com/faction/clientportal/dto/ApplicationSurveyDto.java`
- Create: `backend/src/main/java/com/faction/clientportal/dto/AssessmentSurveyRequestDto.java`
- Create: `backend/src/main/java/com/faction/clientportal/dto/UpdateApplicationSurveyRequest.java`
- Modify: `backend/src/main/java/com/faction/clientportal/dto/SurveyResponseDto.java` (add `previousAnswer`, `boolean changed`)
- Test: `backend/src/test/java/com/faction/clientportal/service/ApplicationSurveyServiceTest.java` (Mockito, in the style of the existing `AssessmentSurveyServiceTest`)

**Interfaces:**
- Consumes: Task 1 entities and repositories; `AccessScopeService.checkApplicationAccess`, `checkAssessmentAccess`, `checkAssessmentEditAccess`, `currentUser`; `ApplicationService.addSystemComment(appId, text, username)`; `AssessmentRepository.findByIdAndDeletedAtIsNull`; `ApplicationRepository.findById`; `SurveyTemplateRepository.findById`.
- Produces (every `Authentication` parameter may be null, which means an internal caller: no checks):
  - `AssessmentSurveyRequestDto assign(String assessmentId, String templateId, String username, Authentication auth)`
  - `List<AssessmentSurveyRequestDto> getForAssessment(String assessmentId, Authentication auth)`
  - `void removeFromAssessment(String assessmentId, String requestId, Authentication auth)`
  - `List<ApplicationSurveyDto> getForApplication(String applicationId, Authentication auth)` (responses omitted, `responses = null`)
  - `ApplicationSurveyDto get(String applicationId, String surveyId, Authentication auth)` (with responses and requests)
  - `ApplicationSurveyDto update(String applicationId, String surveyId, UpdateApplicationSurveyRequest req, String username, Authentication auth)`
  - `void delete(String applicationId, String surveyId, Authentication auth)`
  - `void onAssessmentDeleted(String assessmentId)`
  - `void onAssessmentApplicationChanged(String assessmentId, String oldApplicationId, String username)`
  - `boolean canEdit(ApplicationSurvey s, Authentication auth)`
  - `static int changedCount(ApplicationSurvey s)`
- DTOs:
  - `ApplicationSurveyDto`: `id, applicationId, templateId, templateName, templateActive (boolean), status, responses (List<SurveyResponseDto>), changedCount, completedBy, completedAt, reopenedAt, lastRequestedAssessmentId, lastRequestedAssessmentName, requests (List<AssessmentSurveyRequestDto>), canEdit, createdAt, updatedAt`
  - `AssessmentSurveyRequestDto`: `id, assessmentId, assessmentName, applicationId, applicationSurveyId, templateName, surveyStatus, changedCount, requestedBy, requestedAt, confirmedBy, confirmedAt`
  - `UpdateApplicationSurveyRequest`: `List<SurveyResponseDto> responses; Boolean complete`

Rules (from the spec, in "Behaviour" and "Access rules"):
- **assign:**
  - The assessment must exist and not be deleted, and the caller must pass `checkAssessmentEditAccess`.
  - Find the survey by (assessment.applicationId, templateId).
  - **Absent:** create it, INCOMPLETE, with blank responses from the template questions, and post the "assigned" message.
  - **COMPLETE:** reopen it:
    - status INCOMPLETE;
    - move `completedBy/At` into `previousCompletedBy/At` and clear them;
    - copy every `answer` into `previousAnswer`;
    - set `baselineSet=true` and `reopenedAt=now`;
    - post the "review requested" message.
  - **INCOMPLETE:** don't touch the answers or the baseline. Post "review requested" only if this assessment gets a new request.
  - Then create the request if (assessment, survey) has none. An existing request is returned unchanged.
- **update:**
  - Requires `canEdit`, else `AccessDeniedException`.
  - Responses merge by `questionId`, as today.
  - `complete=true` while INCOMPLETE:
    - status COMPLETE, set `completedBy/At`;
    - stamp `confirmedBy/At` on every open request whose assessment is not deleted;
    - post the "completed" message naming those assessments.
  - `complete=false`: status INCOMPLETE, clear `completedBy/At`. Requests and the baseline stay as they are.
- **removeFromAssessment:**
  - Requires `checkAssessmentEditAccess`. The request must belong to the assessment, else `ResourceNotFoundException`.
  - Delete the request, then call `restoreIfIdle(survey)`.
- **restoreIfIdle (private):** if the survey is INCOMPLETE, `reopenedAt != null`, there are no remaining open requests on non-deleted assessments, and `changedCount == 0`, then set status COMPLETE and `completedBy/At = previousCompletedBy/At`.
- **onAssessmentDeleted:** for each open request of that assessment, call `restoreIfIdle` on its survey. Requests are kept and ignored, because the assessment is soft-deleted.
- **onAssessmentApplicationChanged:**
  - For each request of the assessment: remember the survey's `templateId`, delete the request, and call `restoreIfIdle` on the old survey.
  - Then `assign(assessmentId, templateId, username, null)` for each remembered template.
- **canEdit:**
  - Null auth → true. `super_admin` → true.
  - A caller whose `currentUser` has `isInternal == false`, holds `survey:complete`, and passes `checkApplicationAccess` → true.
  - Otherwise true only if some open request's non-deleted assessment passes `checkAssessmentEditAccess`. Catch `AccessDeniedException` per assessment.
- **changedCount:** when `baselineSet`, count the responses where `!Objects.equals(blankToNull(answer), blankToNull(previousAnswer))`; otherwise 0. `SurveyResponseDto.changed` uses the same rule.
- **get / getForApplication:** require `checkApplicationAccess` on the application (not found → `ResourceNotFoundException`), and the survey must belong to the application. `canEdit` is computed per survey.
- **delete:** requires `checkApplicationAccess` (the controller adds the permission check). Calls `deleteByApplicationSurveyId`, then deletes the survey.

- [ ] **Step 1: Write the failing tests.**

```java
@Test void assign_noSurvey_createsBlankSurveyRequestAndAssignedMessage()
    // status INCOMPLETE, answers null, baselineSet false; request saved; addSystemComment(eq("app-1"), startsWith("**Survey assigned**"), any())
@Test void assign_completeSurvey_reopensWithBaseline()
    // answer "Java" → previousAnswer "Java"; baselineSet true; completedBy null; previousCompletedBy "alice"; message startsWith("**Survey review requested**")
@Test void assignWhileOpen_keepsBaseline_andOneCompletionConfirmsBoth()
    // reopen via a1, owner edits answer to "Kotlin", assign via a2 → previousAnswer still "Java";
    // update(complete=true) → both requests have confirmedBy set; message contains "\"A1\"" and "\"A2\""
@Test void assign_sameTemplateTwiceOnOneAssessment_isIdempotent()   // one request, no second message
@Test void filledBlank_countsAsChanged()      // baselineSet, previousAnswer null, answer "x" → changedCount 1
@Test void neverReopened_hasNoChanges()       // baselineSet false, answers set → changedCount 0
@Test void whitespaceOnlyAnswer_equalsBlank()  // previousAnswer null, answer "  " → not changed
@Test void remove_unchangedAndNoOtherOpenRequest_restoresCompletion()   // status COMPLETE, completedBy "alice"
@Test void remove_withChangedAnswer_leavesOpen()
@Test void remove_otherOpenRequestRemains_leavesOpen()
@Test void remove_requestOfAnotherAssessment_throwsNotFound()
@Test void onAssessmentDeleted_restoresIdleSurvey()
@Test void onAssessmentApplicationChanged_movesRequestToNewApplicationsSurvey()
    // old app survey restored to COMPLETE; new app gets a survey for the same template and a request
@Test void update_withoutEditRight_throwsAccessDenied()
@Test void canEdit_externalOwnerWithSurveyComplete_true()
@Test void canEdit_staffWithEditOnAssessmentWithOpenRequest_true()
@Test void canEdit_staffWhenOnlyRequestIsConfirmed_false()
@Test void delete_removesRequestsThenSurvey()
```

- [ ] **Step 2: Run them.** `mvn test -Dtest=ApplicationSurveyServiceTest`. Expected: FAIL (compile).
- [ ] **Step 3: Implement the service and DTOs** to the rules above.
- [ ] **Step 4: Run them again.** `mvn test -Dtest=ApplicationSurveyServiceTest`. Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -s -m "Application surveys: assign, reopen, confirm and restore rules"`

---

### Task 3: Controllers, removal of the old model, and "Open Surveys"

**Files:**
- Modify: `backend/src/main/java/com/faction/clientportal/controller/v1/AssessmentSurveyController.java` (delegate to `ApplicationSurveyService`; drop PUT)
- Create: `backend/src/main/java/com/faction/clientportal/controller/v1/ApplicationSurveyController.java`
- Delete: `model/AssessmentSurvey.java`, `repository/AssessmentSurveyRepository.java`, `service/AssessmentSurveyService.java`, `dto/AssessmentSurveyDto.java`, `dto/UpdateAssessmentSurveyRequest.java`, `service/AssessmentSurveyServiceTest.java`
- Modify: `service/AssessmentService.java:57,1094-1113` (the "Open Surveys" filter now uses `AssessmentSurveyRequestRepository.findAssessmentIdsWithOpenRequests()`)
- Modify: `audit/NamingActivityDescriptors.java` (whatever references the removed classes)
- Test: rewrite `controller/v1/AssessmentSurveyControllerTest.java`; create `controller/v1/ApplicationSurveyControllerTest.java`; update `AppOwnerScopeTest.surveyAccess_scopedToOwnedApplications`; and add a case to `repository/AssessmentAdvancedSearchTest.java` (or wherever `openSurveys` is tested today)

**Interfaces:**
- Consumes: the Task 2 service methods.
- Produces these HTTP endpoints. All return `JsonApiResponse` via `ResponseUtil`, as today, and keep `@LogActivity(type = "survey")`.
  - `GET  /api/v1/assessments/{assessmentId}/surveys` → `List<AssessmentSurveyRequestDto>`. `@AuthenticatedOnly`.
  - `POST /api/v1/assessments/{assessmentId}/surveys` with body `AddAssessmentSurveyRequest` → 201 `AssessmentSurveyRequestDto`. Permissions as today.
  - `DELETE /api/v1/assessments/{assessmentId}/surveys/{requestId}` → 204. Permissions as today.
  - `GET  /api/v1/applications/{applicationId}/surveys` → `List<ApplicationSurveyDto>`. `@AuthenticatedOnly`.
  - `GET  /api/v1/applications/{applicationId}/surveys/{surveyId}` → `ApplicationSurveyDto`. `@AuthenticatedOnly`.
  - `PUT  /api/v1/applications/{applicationId}/surveys/{surveyId}` with body `UpdateApplicationSurveyRequest` → `ApplicationSurveyDto`. `@RequiresPermission(ASSESSMENTS_EDIT_ALL, ASSESSMENTS_EDIT_TEAM, ASSESSMENTS_EDIT_SELF, SURVEYS_COMPLETE)`, then the service's `canEdit`.
  - `DELETE /api/v1/applications/{applicationId}/surveys/{surveyId}` → 204. `@RequiresPermission` with the same application-edit permissions `ApplicationController`'s PUT uses.

- [ ] **Step 1: Write the failing controller tests.** These are Testcontainers tests in the existing `AssessmentSurveyControllerTest` setup style.

```java
// AssessmentSurveyControllerTest
@Test void addSurvey_createsApplicationSurveyAndRequest()      // 201, $.data.applicationSurveyId exists, $.data.surveyStatus "INCOMPLETE"
@Test void addSurvey_secondAssessmentSameTemplate_reusesSurvey() // same applicationSurveyId on both
@Test void addSurvey_withoutPermission_403()
@Test void getByAssessment_listsRequestsWithConfirmation()
@Test void removeSurvey_deletesRequestOnly_204()                // survey still in application_surveys
// ApplicationSurveyControllerTest
@Test void listForApplication_returnsEverySurvey()               // two templates → two rows, responses null
@Test void ownerCompletes_confirmsOpenRequest()                  // survey:complete token; PUT complete=true → 200; request confirmedBy set
@Test void staffWithoutOpenRequest_canReadButNotEdit()           // assessments:edit:self user not assigned to the requesting assessment: GET 200, PUT 403
@Test void staffAssignedToRequestingAssessment_canEdit()         // PUT 200
@Test void deleteSurvey_withoutApplicationEdit_403()
@Test void surveyOfAnotherApplication_404()
// AppOwnerScopeTest
@Test void surveyAccess_scopedToOwnedApplications()              // GET /applications/{owned}/surveys 200; /applications/{other}/surveys 403
// Open Surveys filter
@Test void openSurveysFilter_onlyAssessmentsWithUnconfirmedRequests()
```

- [ ] **Step 2: Run them.** `mvn test -Dtest='AssessmentSurveyControllerTest,ApplicationSurveyControllerTest,AppOwnerScopeTest'`. Expected: FAIL.
- [ ] **Step 3: Implement the controllers.** Delete the old classes, switch `AssessmentService`'s "Open Surveys" lookup to the request repository, and fix anything that no longer compiles.
- [ ] **Step 4: Run the full suite.** `mvn test`. Expected: PASS, with no failures.
- [ ] **Step 5: Commit.** `git commit -s -m "Application surveys: API, owner/staff edit rules, Open Surveys on requests"`

---

### Task 4: Assessment move and delete hooks

**Files:**
- Modify: `backend/src/main/java/com/faction/clientportal/service/AssessmentService.java` (around line 422, where `setApplicationId` is called; and around line 1323, `deleteAssessment`)
- Test: `backend/src/test/java/com/faction/clientportal/service/AssessmentSurveyLifecycleTest.java` (Testcontainers, so the real wiring runs)

**Interfaces:**
- Consumes: `ApplicationSurveyService.onAssessmentApplicationChanged(assessmentId, oldApplicationId, username)` and `onAssessmentDeleted(assessmentId)`.
- If `ApplicationSurveyService` → `AssessmentRepository` → `AssessmentService` creates a dependency cycle, inject `ApplicationSurveyService` lazily (`@Lazy`). This is the only design latitude in this task.

- [ ] **Step 1: Write the failing tests.**

```java
@Test void movingAssessmentToAnotherApplication_movesItsSurveyRequests()
    // assign t1 on assessment a (app-1, previously COMPLETE survey); updateAssessment(applicationId=app-2)
    // → app-1 survey COMPLETE again, app-2 has a t1 survey with a request for a
@Test void updateWithoutApplicationChange_leavesRequestsAlone()
@Test void deletingAssessment_restoresIdleSurvey()
```

- [ ] **Step 2: Run them.** `mvn test -Dtest=AssessmentSurveyLifecycleTest`. Expected: FAIL.
- [ ] **Step 3: Wire the hooks.** Call `onAssessmentApplicationChanged` only when the new `applicationId` is non-null and differs from the old one. Call `onAssessmentDeleted` after `deletedAt` is saved.
- [ ] **Step 4: Run the full suite.** `mvn test`. Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -s -m "Application surveys: follow assessment moves and deletes"`

---

### Task 5: Search (Applications list `surveyText` and the global search group)

**Files:**
- Modify: `backend/src/main/java/com/faction/clientportal/repository/ApplicationRepository.java` (`searchFiltered`/`searchFilteredInternal`: add an id restriction `boolean byIds, Collection<String> ids`)
- Modify: `backend/src/main/java/com/faction/clientportal/service/ApplicationService.java:348` (new overload with `String surveyText`; the existing overload delegates with `null`)
- Modify: `backend/src/main/java/com/faction/clientportal/controller/v1/ApplicationController.java:88-107` (`@RequestParam(required = false) String surveyText`)
- Modify: `backend/src/main/java/com/faction/clientportal/service/GlobalSearchService.java` and `dto/GlobalSearchResultDto.java` (update the javadoc list of types)
- Test: `repository/ApplicationRepositoryTest.java` (or a new `ApplicationSurveySearchTest.java`, Testcontainers), and `service/GlobalSearchServiceTest.java`

**Interfaces:**
- Consumes: `ApplicationSurveyRepository.findApplicationIdsWithAnswerLike`, `findByApplicationIdIn`; `LikeEscaper.escape`.
- Produces:
  - `ApplicationService.searchApplications(String search, Collection<String> organizationIds, Collection<String> subOrganizationIds, Collection<ApplicationStatus> statuses, String surveyText, Pageable pageable, Authentication auth)`. A blank `surveyText` means no filter. Otherwise resolve `ids = findApplicationIdsWithAnswerLike("%" + LikeEscaper.escape(text.trim().toLowerCase()) + "%")`. The scoped (in-memory) branch keeps only applications in `ids`; the query branch passes `byIds=true, ids` (with a placeholder of `List.of("")` when the list is empty and the flag is false, matching how the existing sets work). If `ids` is empty, return an empty page.
  - `ApplicationSurveyService.searchByAnswer(String query, int size, Authentication auth) → Page<GlobalSearchResultDto.Item>`:
    - calls `applicationService.searchApplications(null, null, null, null, query, PageRequest.of(0, size, Sort.by("name")), auth)`;
    - for each application, finds the first matching response across `findByApplicationIdIn(pageIds)`, choosing the survey with the newest `updatedAt` first;
    - the item is `id=applicationId`, `title=app name`, `subtitle="<templateName> · <questionText>: <snippet>"`, `badge="Retired"` if the template is inactive or missing, else null;
    - the page's total is the application page's total.
  - `static String snippet(String answer, String query)`: strip HTML tags (`replaceAll("<[^>]*>", " ")`), collapse whitespace, and return about 80 characters centred on the first case-insensitive match, with `…` at a cut end.
  - `GlobalSearchService`: a new group `"surveys"`, added after `"applications"`, under the same `APPLICATION_READ` check, built from `applicationSurveyService.searchByAnswer(query, size, authentication)`.

- [ ] **Step 1: Write the failing tests.**

```java
// Testcontainers search test
@Test void surveyText_findsApplicationsByAnswer()          // "struts" → only app with answer "Struts 2.5"
@Test void surveyText_ignoresQuestionText()
@Test void surveyText_includesRetiredTemplates()
@Test void surveyText_escapesLikeWildcards()               // "100%" matches answer "100% uptime" but not "1000 users"; "_" literal
@Test void surveyText_scopedUserSeesOnlyOwnedApplications() // applications:read:owned caller
@Test void surveyText_combinesWithSearchAndStatus()
@Test void searchByAnswer_oneItemPerApplication_withSnippetAndRetiredBadge()
@Test void snippet_stripsHtmlAndCentresOnMatch()
// GlobalSearchServiceTest (Mockito)
@Test void surveysGroupFollowsApplicationReadPermission()  // no application read → searchByAnswer never called
@Test void surveysGroupComesAfterApplications()
```

- [ ] **Step 2: Run them.** `mvn test -Dtest='ApplicationSurveySearchTest,GlobalSearchServiceTest'`. Expected: FAIL.
- [ ] **Step 3: Implement it.**
- [ ] **Step 4: Run the full suite.** `mvn test`. Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -s -m "Search survey answers: Applications filter and global search group"`

---

### Task 6: Frontend types, API and `SurveyDrawer`

**Files:**
- Modify: `frontend/src/types.ts:1371,1639-1664`
- Modify: `frontend/src/api.ts` (the `assessmentSurveysApi` around line 1903; a new `applicationSurveysApi`; `applicationsApi.getAll` filters)
- Modify: `frontend/src/components/SurveyDrawer.tsx`

**Interfaces:**
- Produces:
  - Types:
    - `SurveyResponse` gains `previousAnswer: string | null; changed: boolean`.
    - `ApplicationSurvey` (mirrors `ApplicationSurveyDto`) and `AssessmentSurveyRequest` (mirrors `AssessmentSurveyRequestDto`).
    - `UpdateApplicationSurveyRequest { responses?: SurveyResponse[]; complete?: boolean }`.
    - `GlobalSearchGroupType` adds `'surveys'`.
    - Remove `AssessmentSurvey` and `UpdateAssessmentSurveyRequest`.
  - `assessmentSurveysApi`:
    - `getByAssessment(assessmentId) → ApiResponse<AssessmentSurveyRequest[]>`
    - `add(assessmentId, {templateId}) → ApiResponse<AssessmentSurveyRequest>`
    - `remove(assessmentId, requestId)`
    - (no `update`)
  - `applicationSurveysApi`:
    - `list(applicationId) → ApiResponse<ApplicationSurvey[]>`
    - `get(applicationId, surveyId) → ApiResponse<ApplicationSurvey>`
    - `update(applicationId, surveyId, data) → ApiResponse<ApplicationSurvey>`
    - `remove(applicationId, surveyId)`
  - `applicationsApi.getAll` filters gain `surveyText?: string`.
  - `SurveyDrawer` props: `{ applicationId: string | null; surveyId: string | null; assessmentId?: string; onClose: () => void; onSaved?: (s: ApplicationSurvey) => void }`. It loads with `applicationSurveysApi.get`.
    - Changed answers show a "Changed" pill, and the previous answer appears beneath as muted text ("Previously: …", or "Previously: blank").
    - When `assessmentId` is given, a header line shows "Requested for <assessmentName> · Waiting on owner" or "· Confirmed by <confirmedBy> on <date>", from `survey.requests`.
    - When `!survey.canEdit`, the drawer is read-only and has no Save or Complete buttons.

- [ ] **Step 1: Update the types and API**, then rework `SurveyDrawer` to the props above. The existing callers break; that's expected until Tasks 7 and 8.
- [ ] **Step 2: Check the build.** `npm run build`. Expected: errors only in `ApplicationEdit.tsx`, `ApplicationsAssessmentsTab.tsx` and `CreateAssessment.tsx` (the callers). Fix them minimally enough to compile, by passing the new props; Tasks 7 and 8 finish them.
- [ ] **Step 3: Run the build and lint.** `npm run build && npm run lint`. Expected: clean.
- [ ] **Step 4: Commit.** `git commit -s -m "Frontend: application survey types, API and drawer"`

---

### Task 7: Application page Surveys tab

**Files:**
- Modify: `frontend/src/pages/ApplicationEdit.tsx`:
  - detail tabs around line 1240: add `'surveys'`;
  - the per-assessment Surveys column around lines 414-431 and 763-775;
  - the chat icon map around line 109;
  - the drawer around line 1527.

**Interfaces:**
- Consumes: `applicationSurveysApi`, and `SurveyDrawer` from Task 6.

- [ ] **Step 1: Add a third detail tab, "Surveys".**
  - It's a `DataTable` of `applicationSurveysApi.list(id)`. Columns:
    - **Template:** the name, plus a "Retired" tag when `!templateActive`.
    - **Status:** "Open" or "Complete".
    - **Changed:** shows `changedCount` when it's > 0.
    - **Last confirmed:** `completedBy · date`, or "—".
    - **Last requested by:** `lastRequestedAssessmentName`.
    - **Actions:** Open, which opens the drawer; and Delete, shown when `permissions.canEditApplication` (or the page's existing edit flag). Delete opens a `ConfirmDialog` with `variant="danger"`, title "Delete Survey", message "Delete this survey and its answers? Assessments that requested it will lose the link. This cannot be undone.", confirmText "Delete", and a `deletingSurvey` boolean as `isLoading`.
  - The tab is the same for owners and staff.
- [ ] **Step 2: Read the URL.** The tab is selected by `?tab=surveys`, and `?survey=<id>` opens the drawer on load. Clear `survey` from the URL when the drawer closes.
- [ ] **Step 3: Rework the Assessments tab's Surveys column.** It now fetches `assessmentSurveysApi.getByAssessment` per row (as now), shows the count of requests with `confirmedAt == null`, and its button opens a small list (or the first open request) in `SurveyDrawer` with `assessmentId` set.
- [ ] **Step 4: Add the chat icon.** Add `{ match: '**Survey review requested**', icon: ClipboardList, variant: 'survey' }` to the chat icon map.
- [ ] **Step 5: Run the build and lint.** `npm run build && npm run lint`. Expected: clean.
- [ ] **Step 6: Commit.** `git commit -s -m "Application page: Surveys tab and survey deep links"`

---

### Task 8: Assessment form and Assessments tab

**Files:**
- Modify: `frontend/src/pages/CreateAssessment.tsx:228-235,362-368,1071-1160,1302`
- Modify: `frontend/src/pages/ApplicationsAssessmentsTab.tsx:40-120,205-220,312-325`

- [ ] **Step 1: Rework the survey section in `CreateAssessment.tsx`.**
  - State is now `AssessmentSurveyRequest[]`.
  - Each row shows the template, "Waiting on owner" or "Confirmed by X on date", and "N changed" when `changedCount > 0`. Open launches `SurveyDrawer` with `applicationId`, `applicationSurveyId` and `assessmentId`. Remove calls `assessmentSurveysApi.remove(id, request.id)`.
  - The template picker hides templates already requested on this assessment.
  - Queueing in create mode is unchanged.
- [ ] **Step 2: Update `ApplicationsAssessmentsTab.tsx`.**
  - `surveyMap` is `Record<string, AssessmentSurveyRequest[]>`, and "incomplete" means `confirmedAt == null`.
  - The legacy deep link `?assessment=&survey=` opens that assessment's first open request (or its first request), and ignores a `survey` id it doesn't recognise.
  - The drawer gets `applicationId`, `surveyId` and `assessmentId`.
- [ ] **Step 3: Run the build and lint.** `npm run build && npm run lint`. Expected: clean.
- [ ] **Step 4: Commit.** `git commit -s -m "Assessment form and Assessments tab: per-assessment survey status"`

---

### Task 9: Global search group and the Applications filter

**Files:**
- Modify: `frontend/src/components/GlobalSearch.tsx:16-34,131-138`
- Modify: `frontend/src/pages/Applications.tsx` (search params around line 58; `loadApplications` around line 147; the filter bar)

- [ ] **Step 1: Update `GlobalSearch.tsx`.**
  - `GROUPS` gains `surveys: { label: 'Surveys', icon: ClipboardList, listPath: '/applications', listParam: 'surveyText' }`. Add an optional `listParam` to the meta type (default `'search'`), and use it when building the "more" path.
  - `pathFor('surveys', item)` → `/applications/${id}/edit?tab=surveys`.
- [ ] **Step 2: Add the filter to `Applications.tsx`.**
  - Read `surveyText` from the URL into state, and pass it to `applicationsApi.getAll` filters.
  - Show it as a removable filter chip, "Survey answers: <text>", next to the existing filters, with a text input labelled "Survey answers contain…".
  - Changing it resets to page 0.
- [ ] **Step 3: Run the build and lint.** `npm run build && npm run lint`. Expected: clean.
- [ ] **Step 4: Commit.** `git commit -s -m "Global search: Surveys group; Applications: survey answers filter"`

---

### Task 10: End-to-end check in the running app

- [ ] **Step 1: Run the full suites.** `mvn test` (from `backend/`), then `npm run build && npm run lint` (from `frontend/`). Expected: all pass.
- [ ] **Step 2: Start the app the usual way** (use the `run` skill if needed) against a database that has existing `assessment_surveys` rows. Confirm that Flyway applies `20261209222432` and that the old surveys show up on their applications' Surveys tab.
- [ ] **Step 3: Click through as staff.**
  - Assign template T to assessment A1. The survey is created, and the chat shows "Survey assigned".
  - As the app owner, answer it and mark it complete. A1 shows "Confirmed by …".
  - Assign T to A2. The chat shows "Survey review requested", and the answers are still there.
  - Change one answer and complete. A "Changed" marker shows in the drawer and on A2.
  - Global search for that answer. The Surveys group shows the application, and "See all" opens Applications filtered by the answer.
- [ ] **Step 4: Fix anything found, then commit.** `git commit -s -m "Application surveys: fixes from end-to-end check"`. Skip this step if nothing changed.

Bumping the `core` submodule in enterprise happens after the core PR merges. It isn't part of this plan.
