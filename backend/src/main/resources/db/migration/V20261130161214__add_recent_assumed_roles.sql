-- Super admins' most recent "view as role" choices, stored on the user as a JSON list. Guarded:
-- Flyway runs before Hibernate creates the table on a fresh database.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'users') THEN
    ALTER TABLE users
        ADD COLUMN IF NOT EXISTS recent_assumed_roles JSONB;
  END IF;
END $$;
