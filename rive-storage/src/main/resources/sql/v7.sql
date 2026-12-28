CREATE TABLE disguises (id VARCHAR(36) PRIMARY KEY, player VARCHAR(36), nickname VARCHAR(48), recorded BIGINT);
CREATE INDEX disguise_player ON disguises(player,recorded);
CREATE TABLE chat_snapshots (id VARCHAR(36) PRIMARY KEY, player VARCHAR(36), message TEXT, recorded BIGINT, server_name VARCHAR(48));
CREATE INDEX chat_player ON chat_snapshots(player,recorded);
CREATE INDEX chat_time ON chat_snapshots(recorded);
