CREATE TABLE punishment_templates (
 punishment VARCHAR(36) PRIMARY KEY REFERENCES punishments(id),
 template_key VARCHAR(48) NOT NULL
);
CREATE INDEX sanctions_window ON punishments(player,scope,created);
