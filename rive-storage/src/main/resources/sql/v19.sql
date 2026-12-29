ALTER TABLE presence ADD COLUMN session_id VARCHAR(36);
ALTER TABLE servers ADD COLUMN valid_until BIGINT;
DELETE FROM presence WHERE session_id IS NULL;
DELETE FROM servers WHERE valid_until IS NULL;
CREATE UNIQUE INDEX presence_owner ON presence(id);
