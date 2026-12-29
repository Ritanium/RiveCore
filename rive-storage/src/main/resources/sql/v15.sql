CREATE TABLE rank_metadata (
 rank_id VARCHAR(48) NOT NULL REFERENCES ranks(id) ON DELETE CASCADE,
 meta_key VARCHAR(48) NOT NULL, meta_value VARCHAR(512) NOT NULL,
 PRIMARY KEY(rank_id,meta_key)
);
