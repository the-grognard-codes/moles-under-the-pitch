-- Apply to a verified marker-11 database with writers stopped. Advance the marker after all four tables exist.
CREATE TABLE compact_state (
    match_id VARBINARY(128) PRIMARY KEY,
    storage_version TINYINT NOT NULL,
    generation BIGINT NOT NULL,
    revision INT NOT NULL,
    snapshot LONGBLOB NOT NULL,
    checksum CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    summary TEXT NOT NULL,
    computer_work_until BIGINT NOT NULL,
    terminal BOOLEAN NOT NULL
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
CREATE TABLE compact_record (
    match_id VARBINARY(128) NOT NULL,
    revision INT NOT NULL,
    generation BIGINT NOT NULL,
    record_json MEDIUMBLOB NOT NULL,
    keyframe MEDIUMBLOB,
    PRIMARY KEY(match_id, revision),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
CREATE TABLE compact_receipt (
    match_id VARBINARY(128) NOT NULL,
    actor VARBINARY(128) NOT NULL,
    request_id VARBINARY(256) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision INT NOT NULL,
    code VARCHAR(64) NOT NULL,
    errors BLOB,
    PRIMARY KEY(match_id, actor, request_id),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
CREATE TABLE compact_chat (
    match_id VARBINARY(128) NOT NULL,
    chat_index SMALLINT UNSIGNED NOT NULL,
    at_ms BIGINT NOT NULL,
    revision INT NOT NULL,
    author_id VARBINARY(36) NOT NULL,
    author_role VARCHAR(9) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id VARBINARY(100) NOT NULL,
    message_text VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    spectator_number SMALLINT UNSIGNED,
    PRIMARY KEY(match_id, chat_index),
    UNIQUE KEY chat_request(match_id, author_id, request_id),
    KEY chat_author_index(match_id, author_id, chat_index),
    KEY chat_author_number(match_id, author_id, spectator_number),
    KEY chat_number(match_id, spectator_number),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;
UPDATE ffb_local_schema SET version=12 WHERE version=11;
