ALTER TABLE generation_jobs DROP INDEX uq_generation_first_version,
    ADD COLUMN version_number INT NOT NULL DEFAULT 1,
    ADD COLUMN attempt_number INT NOT NULL DEFAULT 1,
    ADD COLUMN execution_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN lease_until TIMESTAMP(6) NULL,
    ADD UNIQUE KEY uq_generation_version (owner_user_id, upload_id, mode, template_version, version_number);

UPDATE generation_jobs SET lease_until=CURRENT_TIMESTAMP(6)
WHERE status='RUNNING' AND lease_until IS NULL;

CREATE TABLE generation_deletions (
    upload_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    owner_user_id BIGINT NOT NULL,
    object_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_deletion_owner FOREIGN KEY (owner_user_id) REFERENCES users(id)
) ENGINE=InnoDB;
