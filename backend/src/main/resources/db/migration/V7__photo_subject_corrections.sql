CREATE TABLE photo_subject_corrections (
    photo_version_id VARCHAR(36) NOT NULL,
    event_id VARCHAR(36) NOT NULL,
    subject_revision BIGINT NOT NULL,
    reporter_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    include_subject BOOLEAN NOT NULL,
    PRIMARY KEY (photo_version_id, subject_revision, reporter_id, user_id),
    CONSTRAINT fk_correction_version FOREIGN KEY (photo_version_id, event_id) REFERENCES photo_versions (id, event_id),
    CONSTRAINT fk_correction_reporter FOREIGN KEY (event_id, reporter_id) REFERENCES event_members (event_id, user_id),
    CONSTRAINT fk_correction_subject FOREIGN KEY (event_id, user_id) REFERENCES event_members (event_id, user_id)
);
