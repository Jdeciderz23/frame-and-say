package com.groupphoto.consensus.recommendation;

import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.recommendation.SelectionResult.Metrics;
import com.groupphoto.consensus.recommendation.SelectionResult.ReasonCode;
import com.groupphoto.consensus.recommendation.SelectionResult.ReasonCount;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 按 (活动, 用途) 持久化发起人最近一次生成的推荐，供普通成员只读查回。生成接口每次覆盖写入，
 * 因此成员读到的始终是发起人最后一次实际生成的结果，而不是按活动默认目标重新计算。
 */
@Repository
class RecommendationStore {
    private final JdbcClient jdbc;

    RecommendationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record StoredSelection(SelectionResult result, String eligibilityFingerprint) {}

    void save(String eventId, Purpose purpose, SelectionResult result, String fingerprint) {
        jdbc.sql("DELETE FROM recommendation_results WHERE event_id = :eventId AND purpose = :purpose")
                .param("eventId", eventId).param("purpose", purpose.name()).update();
        jdbc.sql("""
                INSERT INTO recommendation_results (event_id, purpose, requested_count, complete,
                    eligible_photo_count, minimum_member_utility, total_member_utility, eligibility_fingerprint)
                VALUES (:eventId, :purpose, :requestedCount, :complete, :eligibleCount, :minUtility, :totalUtility,
                    :fingerprint)
                """).param("eventId", eventId).param("purpose", purpose.name())
                .param("requestedCount", result.requestedCount()).param("complete", result.complete())
                .param("eligibleCount", result.metrics().eligiblePhotoCount())
                .param("minUtility", result.metrics().minimumMemberUtility())
                .param("totalUtility", result.metrics().totalMemberUtility())
                .param("fingerprint", fingerprint).update();

        int order = 0;
        for (String versionId : result.selectedPhotoVersionIds()) {
            jdbc.sql("""
                    INSERT INTO recommendation_selected_versions (event_id, purpose, sort_order, photo_version_id)
                    VALUES (:eventId, :purpose, :order, :versionId)
                    """).param("eventId", eventId).param("purpose", purpose.name())
                    .param("order", order++).param("versionId", versionId).update();
        }
        for (ReasonCount reason : result.reasons()) {
            jdbc.sql("""
                    INSERT INTO recommendation_reasons (event_id, purpose, reason_code, photo_count)
                    VALUES (:eventId, :purpose, :code, :count)
                    """).param("eventId", eventId).param("purpose", purpose.name())
                    .param("code", reason.code().name()).param("count", reason.photoCount()).update();
        }
    }

    Optional<StoredSelection> find(String eventId, Purpose purpose) {
        var head = jdbc.sql("""
                SELECT requested_count, complete, eligible_photo_count, minimum_member_utility,
                    total_member_utility, eligibility_fingerprint
                FROM recommendation_results WHERE event_id = :eventId AND purpose = :purpose
                """).param("eventId", eventId).param("purpose", purpose.name())
                .query((row, index) -> new Head(row.getInt("requested_count"), row.getBoolean("complete"),
                        row.getInt("eligible_photo_count"), row.getObject("minimum_member_utility", Double.class),
                        row.getObject("total_member_utility", Double.class), row.getString("eligibility_fingerprint")))
                .optional();
        if (head.isEmpty()) {
            return Optional.empty();
        }
        Head value = head.orElseThrow();
        List<String> selected = jdbc.sql("""
                SELECT photo_version_id FROM recommendation_selected_versions
                WHERE event_id = :eventId AND purpose = :purpose ORDER BY sort_order
                """).param("eventId", eventId).param("purpose", purpose.name()).query(String.class).list();
        // 与 CandidateFilter 输出的原因顺序一致，避免数据库按字母排序改变成员读到的结果。
        List<ReasonCount> reasons = jdbc.sql("""
                SELECT reason_code, photo_count FROM recommendation_reasons
                WHERE event_id = :eventId AND purpose = :purpose
                """).param("eventId", eventId).param("purpose", purpose.name())
                .query((row, index) -> new ReasonCount(ReasonCode.valueOf(row.getString("reason_code")),
                        row.getInt("photo_count"))).list().stream()
                .sorted(Comparator.comparing(ReasonCount::code)).toList();
        var metrics = new Metrics(value.eligiblePhotoCount(), value.minimumMemberUtility(), value.totalMemberUtility());
        var result = new SelectionResult(purpose, selected, value.requestedCount(), value.complete(), reasons, metrics);
        return Optional.of(new StoredSelection(result, value.eligibilityFingerprint()));
    }

    private record Head(int requestedCount, boolean complete, int eligiblePhotoCount,
                        Double minimumMemberUtility, Double totalMemberUtility, String eligibilityFingerprint) {}
}
