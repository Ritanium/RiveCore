CREATE TABLE punishment_appeals (
 punishment VARCHAR(36) PRIMARY KEY REFERENCES punishments(id),
 submitted_by VARCHAR(36) NOT NULL,
 message TEXT NOT NULL,
 submitted BIGINT NOT NULL,
 decision VARCHAR(16) NOT NULL,
 reviewed_by VARCHAR(36) NOT NULL,
 reviewed BIGINT NOT NULL,
 resolution TEXT NOT NULL
);
CREATE INDEX appeal_queue ON punishment_appeals(decision,submitted,punishment);
CREATE INDEX case_evidence ON punishment_evidence(punishment,recorded);
