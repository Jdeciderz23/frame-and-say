CREATE TABLE oidc_accounts (
    user_id VARCHAR(36) PRIMARY KEY,
    identity_digest CHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL
);
