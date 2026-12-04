CREATE TABLE event_invitations (
    id VARCHAR(36) PRIMARY KEY,
    event_id VARCHAR(36) NOT NULL,
    created_by VARCHAR(64) NOT NULL,
    token_digest CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP(6) NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    accepted_by VARCHAR(64),
    CONSTRAINT fk_invitation_creator FOREIGN KEY (event_id, created_by) REFERENCES event_members (event_id, user_id),
    CONSTRAINT fk_invitation_recipient FOREIGN KEY (event_id, accepted_by) REFERENCES event_members (event_id, user_id),
    CONSTRAINT ck_invitation_not_revoked_after_use CHECK (NOT revoked OR accepted_by IS NULL)
);
