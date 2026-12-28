CREATE TABLE web_sessions (
 token_hash VARCHAR(64) PRIMARY KEY, actor VARCHAR(36), username VARCHAR(64), expires BIGINT,
 single_use INT, server_name VARCHAR(48), protected_ids TEXT
);
CREATE INDEX editor_expiry ON web_sessions(expires);
CREATE TABLE policy_revision (id INT PRIMARY KEY, revision BIGINT);
INSERT INTO policy_revision VALUES (1,0);
CREATE TABLE imports (id VARCHAR(64) PRIMARY KEY, recorded BIGINT, imported_by VARCHAR(36));
