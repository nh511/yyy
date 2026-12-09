CREATE TABLE generation_jobs (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    owner_user_id BIGINT NOT NULL,
    upload_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    mode VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    template_version VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    current_stage VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    active_slot VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL UNIQUE,
    error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_generation_owner FOREIGN KEY (owner_user_id) REFERENCES users(id),
    CONSTRAINT fk_generation_upload FOREIGN KEY (upload_id) REFERENCES uploads(id),
    CONSTRAINT uq_generation_first_version UNIQUE (owner_user_id, upload_id, mode, template_version),
    INDEX idx_generation_queue (status, created_at),
    INDEX idx_generation_owner (owner_user_id, created_at)
) ENGINE=InnoDB;

CREATE TABLE generation_stage_results (
    job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    stage VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result_json JSON NOT NULL,
    completed_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (job_id, stage),
    CONSTRAINT fk_generation_stage_job FOREIGN KEY (job_id) REFERENCES generation_jobs(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE generation_stories (
    job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    story_json JSON NOT NULL,
    published_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_generation_story_job FOREIGN KEY (job_id) REFERENCES generation_jobs(id) ON DELETE CASCADE
) ENGINE=InnoDB;
