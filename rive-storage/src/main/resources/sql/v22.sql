CREATE INDEX names_expiry ON username_history(recorded,player);
CREATE INDEX sessions_expiry ON player_sessions(ended,id);
