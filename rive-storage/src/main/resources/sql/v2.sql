CREATE TABLE ranks (id VARCHAR(48) PRIMARY KEY, weight INT, prefix VARCHAR(512), suffix VARCHAR(512), color VARCHAR(64));
CREATE TABLE rank_inheritance (
 child VARCHAR(48) REFERENCES ranks(id), parent VARCHAR(48) REFERENCES ranks(id), PRIMARY KEY(child,parent)
);
CREATE TABLE permission_rules (
 owner_id VARCHAR(48), kind VARCHAR(8), node VARCHAR(160), allowed INT, context_key VARCHAR(220),
 expires BIGINT, PRIMARY KEY(owner_id,kind,node,context_key)
);
CREATE INDEX rules_node ON permission_rules(node);
CREATE TABLE rank_grants (
 id VARCHAR(36) PRIMARY KEY, player VARCHAR(36), rank_id VARCHAR(48), issuer VARCHAR(36),
 reason TEXT, created BIGINT, starts BIGINT, ends BIGINT, scope VARCHAR(48), revoked_by VARCHAR(36), revoked_at BIGINT
);
CREATE INDEX grants_player ON rank_grants(player,ends);
CREATE INDEX grants_rank ON rank_grants(rank_id,ends);
