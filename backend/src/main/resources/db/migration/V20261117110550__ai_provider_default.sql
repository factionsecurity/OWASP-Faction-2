-- ai_provider_config gains is_default: the admin's explicit default provider ("Make default"). At most one row has it,
-- enforced by AiProviderConfigService. Existing rows get false, which keeps today's implicit default rule.
-- Guarded for fresh installs, where the table doesn't exist yet at migration time.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_name = 'ai_provider_config') THEN
    ALTER TABLE ai_provider_config ADD COLUMN IF NOT EXISTS is_default BOOLEAN NOT NULL DEFAULT FALSE;
  END IF;
END $$;
