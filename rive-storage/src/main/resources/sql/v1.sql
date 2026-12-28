CREATE TABLE IF NOT EXISTS rive_lock (id INT PRIMARY KEY, revision BIGINT NOT NULL);
INSERT INTO rive_lock VALUES (1,0);
CREATE TABLE IF NOT EXISTS players (
 id VARCHAR(36) PRIMARY KEY, username VARCHAR(64) NOT NULL, lookup_name VARCHAR(64) NOT NULL,
 first_join BIGINT NOT NULL, last_seen BIGINT NOT NULL, played BIGINT NOT NULL
);
CREATE INDEX player_names ON players(lookup_name,last_seen);
CREATE TABLE IF NOT EXISTS username_history (
 player VARCHAR(36) REFERENCES players(id), username VARCHAR(64), recorded BIGINT, PRIMARY KEY(player,recorded)
);
CREATE TABLE IF NOT EXISTS player_sessions (
 id VARCHAR(36) PRIMARY KEY, player VARCHAR(36) NOT NULL REFERENCES players(id), server_name VARCHAR(48) NOT NULL,
 started BIGINT NOT NULL, ended BIGINT
);
CREATE INDEX sessions_player ON player_sessions(player, started);
CREATE TABLE IF NOT EXISTS audit_logs (
 correlation VARCHAR(36) PRIMARY KEY, actor VARCHAR(36), actor_name VARCHAR(64), subject_id VARCHAR(100),
 action_name VARCHAR(64), old_value TEXT, new_value TEXT, reason TEXT, server_name VARCHAR(48), recorded BIGINT, outcome VARCHAR(16)
);
CREATE INDEX audit_subject ON audit_logs(subject_id,recorded);
CREATE INDEX audit_actor ON audit_logs(actor,recorded);
CREATE INDEX audit_action ON audit_logs(action_name,recorded);
