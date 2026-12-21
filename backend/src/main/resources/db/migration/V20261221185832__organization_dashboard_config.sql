-- Organizational Dashboard settings: one row, id 'default'. The row is created on the first save;
-- until then the application reads the defaults (show exceptions on, planned remediation off,
-- exceptions tracked as they are today).
--
-- A fresh database gets the table from Hibernate; this creates it where Flyway runs first, and
-- brings a table Hibernate already created in line with the entity.
CREATE TABLE IF NOT EXISTS organization_dashboard_config (
    id                         VARCHAR(255) PRIMARY KEY,
    show_exceptions            BOOLEAN NOT NULL DEFAULT TRUE,
    show_planned_remediation   BOOLEAN NOT NULL DEFAULT FALSE,
    exceptions_tracked_as_open BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at                 TIMESTAMP,
    updated_by                 VARCHAR(255)
);

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'organization_dashboard_config') THEN
    ALTER TABLE organization_dashboard_config
        ADD COLUMN IF NOT EXISTS show_exceptions BOOLEAN NOT NULL DEFAULT TRUE;
    ALTER TABLE organization_dashboard_config
        ADD COLUMN IF NOT EXISTS show_planned_remediation BOOLEAN NOT NULL DEFAULT FALSE;
    ALTER TABLE organization_dashboard_config
        ADD COLUMN IF NOT EXISTS exceptions_tracked_as_open BOOLEAN NOT NULL DEFAULT FALSE;
  END IF;
END $$;
