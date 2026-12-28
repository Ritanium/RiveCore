ALTER TABLE kit_cooldowns ADD COLUMN claim_id VARCHAR(36);
ALTER TABLE kit_cooldowns ADD COLUMN pending_until BIGINT;
CREATE INDEX pending_kits ON kit_cooldowns(kit,pending_until);
