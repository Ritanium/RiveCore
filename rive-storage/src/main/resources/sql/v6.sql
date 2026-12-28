CREATE TABLE servers (id VARCHAR(48) PRIMARY KEY, heartbeat BIGINT, online_count INT, capacity INT, tps REAL);
CREATE TABLE presence (id VARCHAR(36), server_name VARCHAR(48), username VARCHAR(64), PRIMARY KEY(id,server_name));
CREATE INDEX server_players ON presence(server_name);
CREATE TABLE network_flags (flag_id VARCHAR(80) PRIMARY KEY, setting_value VARCHAR(128));
