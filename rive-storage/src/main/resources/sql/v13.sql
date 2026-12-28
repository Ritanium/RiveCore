ALTER TABLE staff_sessions ADD COLUMN return_pending INT NOT NULL DEFAULT 0;
UPDATE staff_sessions SET return_pending=1 WHERE ended=0 AND origin<>'';
CREATE INDEX pending_staff ON staff_sessions(player,server_name,return_pending,started);
