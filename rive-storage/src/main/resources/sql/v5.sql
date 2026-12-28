CREATE TABLE reports (
 id VARCHAR(36) PRIMARY KEY, creator VARCHAR(36), target VARCHAR(36), category VARCHAR(48), reason TEXT,
 priority INT, created BIGINT, assignee VARCHAR(36), resolved BIGINT, resolution TEXT, server_name VARCHAR(48), evidence TEXT
);
CREATE INDEX reports_state ON reports(resolved,priority,created);
CREATE INDEX reports_owner ON reports(creator,created);
CREATE TABLE staff_notes (id VARCHAR(36) PRIMARY KEY, target VARCHAR(36), issuer VARCHAR(36), body TEXT, recorded BIGINT);
CREATE INDEX notes_player ON staff_notes(target,recorded);
CREATE TABLE staff_sessions (id VARCHAR(36) PRIMARY KEY, player VARCHAR(36), server_name VARCHAR(48), started BIGINT, ended BIGINT, origin VARCHAR(400));
CREATE INDEX staff_id ON staff_sessions(player,ended);
