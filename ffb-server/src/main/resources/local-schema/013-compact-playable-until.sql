-- Apply after the game-only clear, with writers stopped.
ALTER TABLE compact_state ADD COLUMN playable_until BIGINT NOT NULL,
    ADD INDEX (playable_until);
UPDATE ffb_local_schema SET version=13 WHERE version=12;
