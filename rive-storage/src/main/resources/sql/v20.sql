CREATE TABLE network_requests (
 id VARCHAR(36) PRIMARY KEY,
 actor VARCHAR(36) NOT NULL,
 actor_name VARCHAR(64) NOT NULL,
 session_id VARCHAR(36) NOT NULL,
 origin VARCHAR(48) NOT NULL,
 destination VARCHAR(48) NOT NULL,
 operation VARCHAR(24) NOT NULL,
 entry_node VARCHAR(160) NOT NULL,
 action_node VARCHAR(160) NOT NULL,
 expires BIGINT NOT NULL,
 state VARCHAR(12) NOT NULL,
 result_text VARCHAR(500) NOT NULL
);
CREATE INDEX network_request_expiry ON network_requests(expires);
CREATE INDEX network_request_actor ON network_requests(actor,expires);
