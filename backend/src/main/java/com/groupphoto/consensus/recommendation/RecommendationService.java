package com.groupphoto.consensus.recommendation;

import com.groupphoto.consensus.authorization.ConsentService;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.membership.EventMembership;
import com.groupphoto.consensus.recommendation.SelectionInput.Candidate;
import com.groupphoto.consensus.recommendation.SelectionInput.EventMember;
import com.groupphoto.consensus.recommendation.SelectionInput.Preference;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class RecommendationService {
    private final EventMembership membership;
    private final ConsentService consents;
    private final JdbcClient jdbc;

    RecommendationService(EventMembership membership, ConsentService consents, JdbcClient jdbc) {
        this.membership = membership;
        this.consents = consents;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SelectionResult select(String eventId, String actorId, int count, Purpose purpose) {
        var candidates = consents.recommendationEligibility(eventId, actorId, purpose).stream()
                .map(row -> new Candidate(row.photoId(), row.photoVersionId(), row.subjectRevision(), row.eligibility()))
                .toList();
        var members = membership.list(eventId, actorId).stream().map(row -> new EventMember(row.userId())).toList();
        return FairSelector.select(new SelectionInput(eventId, purpose, count, members, candidates,
                preferences(eventId, candidates)));
    }

    private List<Preference> preferences(String eventId, List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT m.user_id, v.id AS photo_version_id, p.preference_value
                FROM event_members m
                JOIN photo_versions v ON v.event_id = m.event_id AND v.id IN (:versions)
                LEFT JOIN photo_preferences p ON p.photo_version_id = v.id
                    AND p.event_id = m.event_id AND p.user_id = m.user_id
                WHERE m.event_id = :eventId
                """).param("eventId", eventId).param("versions", candidates.stream().map(Candidate::photoVersionId).toList())
                .query((row, index) -> new Preference(row.getString("user_id"), row.getString("photo_version_id"),
                        row.getObject("preference_value", Integer.class))).list();
    }
}
