package com.groupphoto.consensus.recommendation;

import com.groupphoto.consensus.authorization.ConsentService;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.membership.EventMembership;
import com.groupphoto.consensus.recommendation.SelectionInput.Candidate;
import com.groupphoto.consensus.recommendation.SelectionInput.EventMember;
import com.groupphoto.consensus.recommendation.SelectionInput.Preference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class RecommendationService {
    private final EventMembership membership;
    private final ConsentService consents;
    private final RecommendationStore store;
    private final JdbcClient jdbc;

    RecommendationService(EventMembership membership, ConsentService consents, RecommendationStore store,
                          JdbcClient jdbc) {
        this.membership = membership;
        this.consents = consents;
        this.store = store;
        this.jdbc = jdbc;
    }

    /** 发起人生成推荐：允许指定本次目标，落库按 (活动, 用途) 供成员只读查回。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SelectionResult select(String eventId, String actorId, int count, Purpose purpose) {
        membership.requireOrganizer(eventId, actorId);
        // READ_COMMITTED + 活动行锁串行化并发生成，保证等锁放行后 DELETE 可见上一事务提交的记录，
        // 避免两个写入方同时 DELETE 未命中后 INSERT 触发复合主键冲突。
        membership.lockEvent(eventId);
        var eligibilities = consents.recommendationEligibility(eventId, actorId, purpose);
        SelectionResult result = compute(eventId, actorId, count, purpose, eligibilities);
        store.save(eventId, purpose, result, eligibilityFingerprint(eligibilities));
        return result;
    }

    /** 普通成员只读查看发起人已生成的那一份推荐，不重算、不改变状态。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SelectionResult read(String eventId, String actorId, Purpose purpose) {
        membership.requireMember(eventId, actorId);
        RecommendationStore.StoredSelection stored = store.find(eventId, purpose)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "The organizer has not generated a recommendation for this purpose"));
        String currentFingerprint = eligibilityFingerprint(consents.recommendationEligibility(eventId, actorId, purpose));
        boolean stale = !stored.eligibilityFingerprint().equals(currentFingerprint);
        return stale ? new SelectionResult(stored.result().purpose(), stored.result().selectedPhotoVersionIds(),
                stored.result().requestedCount(), stored.result().complete(), stored.result().reasons(),
                stored.result().metrics(), true) : stored.result();
    }

    private SelectionResult compute(String eventId, String actorId, int count, Purpose purpose,
                                    List<ConsentService.RecommendationEligibility> eligibilities) {
        var candidates = eligibilities.stream()
                .map(row -> new Candidate(row.photoId(), row.photoVersionId(), row.subjectRevision(), row.eligibility()))
                .toList();
        var members = membership.list(eventId, actorId).stream().map(row -> new EventMember(row.userId())).toList();
        return FairSelector.select(new SelectionInput(eventId, purpose, count, members, candidates,
                preferences(eventId, members, candidates)));
    }

    /**
     * 资格指纹：把当前用途的所有候选（版本、名单修订与授权结论）排序后哈希。读取时重算比对，
     * 用于识别已保存结果是否因授权或名单变化而失效；不包含评分或成员列表变化。
     */
    private String eligibilityFingerprint(List<ConsentService.RecommendationEligibility> eligibilities) {
        String canonical = eligibilities.stream()
                .sorted(Comparator.comparing(ConsentService.RecommendationEligibility::photoVersionId))
                .map(row -> row.photoVersionId() + ":" + row.subjectRevision() + ":"
                        + row.eligibility().eligible() + ":" + row.eligibility().reason())
                .collect(Collectors.joining(","));
        return sha256(canonical);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private List<Preference> preferences(String eventId, List<EventMember> members, List<Candidate> candidates) {
        if (members.isEmpty() || candidates.isEmpty()) {
            return List.of();
        }
        // READ_COMMITTED 下本次只为已读取的成员构造评分矩阵，中途入组的成员从下一次生成开始计入。
        return jdbc.sql("""
                SELECT m.user_id, v.id AS photo_version_id, p.preference_value
                FROM event_members m
                JOIN photo_versions v ON v.event_id = m.event_id AND v.id IN (:versions)
                LEFT JOIN photo_preferences p ON p.photo_version_id = v.id
                    AND p.event_id = m.event_id AND p.user_id = m.user_id
                WHERE m.event_id = :eventId AND m.user_id IN (:memberIds)
                """).param("eventId", eventId)
                .param("memberIds", members.stream().map(EventMember::memberId).toList())
                .param("versions", candidates.stream().map(Candidate::photoVersionId).toList())
                .query((row, index) -> new Preference(row.getString("user_id"), row.getString("photo_version_id"),
                        row.getObject("preference_value", Integer.class))).list();
    }
}
