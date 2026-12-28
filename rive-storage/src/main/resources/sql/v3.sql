CREATE TABLE punishments (
 id VARCHAR(36) PRIMARY KEY, player VARCHAR(36), kind VARCHAR(24), issuer VARCHAR(36), reason TEXT,
 created BIGINT, expires BIGINT, scope VARCHAR(48), silent_flag INT, address_key VARCHAR(64),
 revoked_by VARCHAR(36), revoked_at BIGINT, revoke_reason TEXT
);
CREATE INDEX sanctions_target ON punishments(player,expires);
CREATE INDEX sanctions_addr ON punishments(address_key,expires);
CREATE INDEX sanctions_staff ON punishments(issuer,created);
CREATE TABLE punishment_evidence (id VARCHAR(36) PRIMARY KEY, punishment VARCHAR(36) REFERENCES punishments(id), actor VARCHAR(36), url TEXT, recorded BIGINT);
CREATE TABLE login_history (player VARCHAR(36), address_key VARCHAR(64), recorded BIGINT, PRIMARY KEY(player,address_key));
CREATE INDEX login_keys ON login_history(address_key);
