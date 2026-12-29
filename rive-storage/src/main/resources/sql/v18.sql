CREATE TABLE command_uses (
 player VARCHAR(36) NOT NULL,
 label VARCHAR(48) NOT NULL,
 token VARCHAR(36) NOT NULL UNIQUE,
 server_name VARCHAR(48) NOT NULL,
 started BIGINT NOT NULL,
 cooldown_until BIGINT NOT NULL,
 previous_until BIGINT NOT NULL,
 pending INT NOT NULL,
 currency VARCHAR(48) NOT NULL,
 cost BIGINT NOT NULL,
 PRIMARY KEY (player,label)
);
