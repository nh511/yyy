ALTER TABLE generation_jobs
    ADD COLUMN quality_status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
    ADD COLUMN quality_correction_count INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_quality_correction_budget CHECK (quality_correction_count BETWEEN 0 AND 2);

UPDATE generation_jobs
SET quality_status='LEGACY' WHERE status='SUCCEEDED';

CREATE TABLE generation_quality_reports (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    check_number INT NOT NULL,
    report_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    passed BOOLEAN NOT NULL,
    issues_json JSON NOT NULL,
    before_summary JSON NULL,
    after_summary JSON NULL,
    rule_version VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    scene_version VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    prompt_version VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    correction_number INT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_quality_report_job FOREIGN KEY (job_id) REFERENCES generation_jobs(id) ON DELETE CASCADE,
    UNIQUE KEY uq_quality_report_check (job_id, check_number)
) ENGINE=InnoDB;
