-- 发起人每次生成的推荐结果按 (活动, 用途) 落库，普通成员只读查看发起人实际生成的那一份，
-- 而不是按活动保存目标重新计算。资格指纹用于在读取时识别结果是否已因授权/名单变化而失效。
CREATE TABLE recommendation_results (
    event_id VARCHAR(36) NOT NULL,
    purpose VARCHAR(24) NOT NULL CHECK (purpose IN ('INTERNAL_SHARE', 'PUBLIC_POST')),
    requested_count INTEGER NOT NULL,
    complete BOOLEAN NOT NULL,
    eligible_photo_count INTEGER NOT NULL,
    minimum_member_utility DOUBLE,
    total_member_utility DOUBLE,
    eligibility_fingerprint VARCHAR(64) NOT NULL,
    PRIMARY KEY (event_id, purpose),
    CONSTRAINT fk_recommendation_event FOREIGN KEY (event_id) REFERENCES events (id)
);

CREATE TABLE recommendation_selected_versions (
    event_id VARCHAR(36) NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    sort_order INTEGER NOT NULL,
    photo_version_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (event_id, purpose, sort_order),
    CONSTRAINT fk_recommendation_selected FOREIGN KEY (event_id, purpose)
        REFERENCES recommendation_results (event_id, purpose) ON DELETE CASCADE
);

CREATE TABLE recommendation_reasons (
    event_id VARCHAR(36) NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    reason_code VARCHAR(32) NOT NULL,
    photo_count INTEGER NOT NULL,
    PRIMARY KEY (event_id, purpose, reason_code),
    CONSTRAINT fk_recommendation_reasons FOREIGN KEY (event_id, purpose)
        REFERENCES recommendation_results (event_id, purpose) ON DELETE CASCADE
);
