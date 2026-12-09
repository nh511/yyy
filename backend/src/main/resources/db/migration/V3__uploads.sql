CREATE TABLE uploads (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    owner_user_id BIGINT NOT NULL,
    object_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    original_filename VARCHAR(255) NOT NULL,
    detected_format VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    size_bytes BIGINT NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    storage_state VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_upload_owner FOREIGN KEY (owner_user_id) REFERENCES users(id),
    INDEX idx_upload_owner_state_created (owner_user_id, storage_state, created_at)
) ENGINE=InnoDB;
