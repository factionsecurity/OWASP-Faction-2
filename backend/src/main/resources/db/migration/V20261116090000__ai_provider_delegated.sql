-- ai_provider_config gains a DELEGATED provider type and a delegate_key column.
-- ddl-auto=update does not reliably add columns or relax Hibernate's enum check on existing
-- instances. Guarded for fresh installs, where the table doesn't exist yet at migration time.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'ai_provider_config') THEN
    ALTER TABLE ai_provider_config ADD COLUMN IF NOT EXISTS delegate_key VARCHAR(255);
    ALTER TABLE ai_provider_config DROP CONSTRAINT IF EXISTS ai_provider_config_provider_type_check;
  END IF;
END $$;
