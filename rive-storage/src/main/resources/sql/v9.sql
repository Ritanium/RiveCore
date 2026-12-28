CREATE TABLE login_factors (
    player VARCHAR(36) PRIMARY KEY, last_step BIGINT NOT NULL, failures INT NOT NULL, blocked_until BIGINT NOT NULL
);
CREATE TABLE spent_recovery (
    player VARCHAR(36), code_hash VARCHAR(64), recorded BIGINT NOT NULL, PRIMARY KEY(player,code_hash)
);
