CREATE TABLE live_revisions (
 category VARCHAR(12) NOT NULL, subject_id VARCHAR(36) NOT NULL, revision BIGINT NOT NULL,
 PRIMARY KEY(category,subject_id)
);
CREATE INDEX live_revision_seq ON live_revisions(revision);
