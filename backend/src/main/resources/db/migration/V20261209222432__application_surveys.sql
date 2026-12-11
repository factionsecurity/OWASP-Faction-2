-- Surveys move from per-assessment to per-application: one living survey per
-- (application, template), linked to assessments by request rows.

CREATE TABLE IF NOT EXISTS application_surveys (
    id                    VARCHAR(255) NOT NULL PRIMARY KEY,
    application_id        VARCHAR(255),
    template_id           VARCHAR(255),
    template_name         VARCHAR(255),
    status                SMALLINT,
    responses             JSONB,
    completed_by          VARCHAR(255),
    completed_at          TIMESTAMP(6) WITH TIME ZONE,
    previous_completed_by VARCHAR(255),
    previous_completed_at TIMESTAMP(6) WITH TIME ZONE,
    baseline_set          BOOLEAN NOT NULL DEFAULT FALSE,
    reopened_at           TIMESTAMP(6) WITH TIME ZONE,
    created_by            VARCHAR(255),
    last_updated_by       VARCHAR(255),
    created_at            TIMESTAMP(6) WITH TIME ZONE,
    updated_at            TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT uq_application_surveys_app_template UNIQUE (application_id, template_id)
);
CREATE INDEX IF NOT EXISTS idx_application_surveys_applicationid ON application_surveys (application_id);

CREATE TABLE IF NOT EXISTS assessment_survey_requests (
    id                    VARCHAR(255) NOT NULL PRIMARY KEY,
    assessment_id         VARCHAR(255),
    application_survey_id VARCHAR(255),
    requested_by          VARCHAR(255),
    requested_at          TIMESTAMP(6) WITH TIME ZONE,
    confirmed_by          VARCHAR(255),
    confirmed_at          TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT uq_assessment_survey_requests UNIQUE (assessment_id, application_survey_id)
);
CREATE INDEX IF NOT EXISTS idx_assessment_survey_requests_assessmentid ON assessment_survey_requests (assessment_id);
CREATE INDEX IF NOT EXISTS idx_assessment_survey_requests_surveyid ON assessment_survey_requests (application_survey_id);

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'assessment_surveys')
     AND EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'assessments') THEN

    -- One survey per (application, template): the newest old row wins and keeps its id.
    INSERT INTO application_surveys (id, application_id, template_id, template_name, status, responses,
            completed_by, completed_at, previous_completed_by, previous_completed_at, baseline_set,
            created_by, last_updated_by, created_at, updated_at)
    SELECT DISTINCT ON (a.application_id, s.template_id)
           s.id, a.application_id, s.template_id, s.template_name, s.status, s.responses,
           s.completed_by, s.completed_at,
           (SELECT p.completed_by FROM assessment_surveys p JOIN assessments pa ON pa.id = p.assessment_id
             WHERE pa.application_id = a.application_id AND p.template_id = s.template_id AND p.status = 1
               AND pa.deleted_at IS NULL
             ORDER BY p.updated_at DESC NULLS LAST LIMIT 1),
           (SELECT p.completed_at FROM assessment_surveys p JOIN assessments pa ON pa.id = p.assessment_id
             WHERE pa.application_id = a.application_id AND p.template_id = s.template_id AND p.status = 1
               AND pa.deleted_at IS NULL
             ORDER BY p.updated_at DESC NULLS LAST LIMIT 1),
           FALSE,
           s.created_by, s.last_updated_by, s.created_at, s.updated_at
      FROM assessment_surveys s
      JOIN assessments a ON a.id = s.assessment_id
     WHERE a.deleted_at IS NULL AND a.application_id IS NOT NULL
     ORDER BY a.application_id, s.template_id, s.updated_at DESC NULLS LAST
    ON CONFLICT DO NOTHING;

    -- One request per (assessment, survey), from that assessment's newest old row.
    INSERT INTO assessment_survey_requests (id, assessment_id, application_survey_id,
            requested_by, requested_at, confirmed_by, confirmed_at)
    SELECT DISTINCT ON (s.assessment_id, n.id)
           s.id, s.assessment_id, n.id,
           s.created_by, s.created_at,
           CASE WHEN s.status = 1 THEN s.completed_by END,
           CASE WHEN s.status = 1 THEN s.completed_at END
      FROM assessment_surveys s
      JOIN assessments a ON a.id = s.assessment_id
      JOIN application_surveys n ON n.application_id = a.application_id AND n.template_id = s.template_id
     WHERE a.deleted_at IS NULL AND a.application_id IS NOT NULL
     ORDER BY s.assessment_id, n.id, s.updated_at DESC NULLS LAST
    ON CONFLICT DO NOTHING;
  END IF;
END $$;
