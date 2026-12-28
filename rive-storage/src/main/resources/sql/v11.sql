CREATE TABLE discord_pending (
 player VARCHAR(36) PRIMARY KEY, guild_id VARCHAR(20) NOT NULL, discord_id VARCHAR(20) NOT NULL,
 server_name VARCHAR(48) NOT NULL, code_hash VARCHAR(64) NOT NULL UNIQUE, expires BIGINT NOT NULL
);
CREATE TABLE discord_links (
 player VARCHAR(36) PRIMARY KEY, guild_id VARCHAR(20) NOT NULL, discord_id VARCHAR(20) NOT NULL,
 server_name VARCHAR(48) NOT NULL, linked BIGINT NOT NULL, UNIQUE(guild_id,discord_id)
);
CREATE TABLE discord_receipts (interaction_id VARCHAR(20) PRIMARY KEY, expires BIGINT NOT NULL);
CREATE INDEX discord_receipts_expiry ON discord_receipts(expires);
CREATE TABLE discord_requests (
 interaction_id VARCHAR(20) PRIMARY KEY, player VARCHAR(36) NOT NULL, guild_id VARCHAR(20) NOT NULL,
 discord_id VARCHAR(20) NOT NULL, server_name VARCHAR(48) NOT NULL, command_name VARCHAR(16) NOT NULL,
 arguments TEXT NOT NULL, expires BIGINT NOT NULL
);
CREATE INDEX discord_server ON discord_requests(server_name,expires);
