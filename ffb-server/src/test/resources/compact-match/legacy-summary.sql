CREATE TABLE ffb_recovery_summary (
    match_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    generation BIGINT NOT NULL,
    summary TEXT NOT NULL,
    playable_until BIGINT NOT NULL,
    INDEX (playable_until),
    FOREIGN KEY (match_id) REFERENCES ffb_match_recovery(matchid) ON DELETE CASCADE
) ENGINE=InnoDB
