CREATE TABLE compact_state (
    match_id VARBINARY(128) PRIMARY KEY,
    storage_version TINYINT NOT NULL,
    generation BIGINT NOT NULL,
    revision INT NOT NULL,
    snapshot LONGBLOB NOT NULL,
    checksum CHAR(64) CHARACTER SET ascii NOT NULL,
    digest CHAR(64) CHARACTER SET ascii NOT NULL,
    summary TEXT NOT NULL,
    computer_work_until BIGINT NOT NULL,
    terminal BOOLEAN NOT NULL,
    playable_until BIGINT NOT NULL,
    INDEX (playable_until)
) ENGINE=InnoDB;
CREATE TABLE compact_record (
    match_id VARBINARY(128) NOT NULL,
    revision INT NOT NULL,
    generation BIGINT NOT NULL,
    record_json MEDIUMBLOB NOT NULL,
    keyframe MEDIUMBLOB,
    PRIMARY KEY(match_id, revision),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB;
CREATE TABLE compact_receipt (
    match_id VARBINARY(128) NOT NULL,
    actor VARBINARY(128) NOT NULL,
    request_id VARBINARY(256) NOT NULL,
    fingerprint CHAR(64) CHARACTER SET ascii NOT NULL,
    revision INT NOT NULL,
    code VARCHAR(64) NOT NULL,
    errors BLOB,
    PRIMARY KEY(match_id, actor, request_id),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB;
CREATE TABLE compact_chat (
    match_id VARBINARY(128) NOT NULL,
    chat_index SMALLINT UNSIGNED NOT NULL,
    at_ms BIGINT NOT NULL,
    revision INT NOT NULL,
    author_id VARBINARY(36) NOT NULL,
    author_role VARCHAR(9) CHARACTER SET ascii NOT NULL,
    request_id VARBINARY(100) NOT NULL,
    message_text VARCHAR(300) CHARACTER SET utf8mb4 NOT NULL,
    spectator_number SMALLINT UNSIGNED,
    PRIMARY KEY(match_id, chat_index),
    UNIQUE KEY(match_id, author_id, request_id),
    KEY(match_id, author_id, chat_index),
    KEY(match_id, author_id, spectator_number),
    KEY(match_id, spectator_number),
    FOREIGN KEY(match_id) REFERENCES compact_state(match_id)
) ENGINE=InnoDB;
