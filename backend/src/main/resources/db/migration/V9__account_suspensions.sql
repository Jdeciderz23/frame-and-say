CREATE TABLE account_suspensions (
    target_user_id VARCHAR(64) PRIMARY KEY,
    actor_user_id VARCHAR(64) NOT NULL,
    action VARCHAR(16) NOT NULL CHECK (action = 'SUSPEND'),
    result VARCHAR(16) NOT NULL CHECK (result = 'SUSPENDED'),
    occurred_at TIMESTAMP(6) NOT NULL
);
