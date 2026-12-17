package com.groupphoto.consensus.membership;

import java.util.List;
import java.util.Optional;

import com.groupphoto.consensus.identity.AccountDirectory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EventMembership {
    private static final String ORGANIZER = "ORGANIZER";
    private static final String PARTICIPANT = "PARTICIPANT";
    private static final String MEMBER_DETAILS = """
            SELECT m.user_id, m.role, COALESCE(oidc.display_name, m.user_id) AS display_name
            FROM event_members m LEFT JOIN oidc_accounts oidc ON oidc.user_id = m.user_id
            WHERE m.event_id = ?
            """;
    private static final RowMapper<Member> MEMBER_ROW = (row, index) ->
            new Member(row.getString("user_id"), row.getString("display_name"), row.getString("role"));
    private final JdbcTemplate jdbc;
    private final AccountDirectory accounts;

    public EventMembership(JdbcTemplate jdbc, AccountDirectory accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    public boolean isMember(String eventId, String actorId) {
        return role(eventId, actorId).isPresent();
    }

    public void requireMember(String eventId, String actorId) {
        if (!isMember(eventId, actorId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Event membership is required");
        }
    }

    public boolean isOrganizer(String eventId, String actorId) {
        return role(eventId, actorId).filter(ORGANIZER::equals).isPresent();
    }

    public void requireOrganizer(String eventId, String actorId) {
        if (!isOrganizer(eventId, actorId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Event organizer permission is required");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void addOrganizer(String eventId, String actorId) {
        insert(eventId, actorId, ORGANIZER);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockEvent(String eventId) {
        List<String> found = jdbc.queryForList("SELECT id FROM events WHERE id = ? FOR UPDATE", String.class, eventId);
        if (found.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
    }

    public List<Member> list(String eventId, String actorId) {
        requireMember(eventId, actorId);
        return jdbc.query(MEMBER_DETAILS + "ORDER BY m.role, m.user_id", MEMBER_ROW, eventId);
    }

    public void addParticipant(String eventId, String actorId, String targetId) {
        requireOrganizer(eventId, actorId);
        if (!accounts.isProvisioned(targetId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        }
        ensureParticipant(eventId, targetId);
    }

    void ensureParticipant(String eventId, String targetId) {
        try {
            insert(eventId, targetId, PARTICIPANT);
        } catch (DuplicateKeyException ignored) {
            // Repeated adds are idempotent and never change a member's role.
        }
    }

    Member requireMemberRecord(String eventId, String userId) {
        return jdbc.query(MEMBER_DETAILS + "AND m.user_id = ?", MEMBER_ROW, eventId, userId)
                .stream().findFirst().orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.FORBIDDEN, "Event membership is required"));
    }

    private Optional<String> role(String eventId, String actorId) {
        return jdbc.queryForList("""
                SELECT role FROM event_members WHERE event_id = ? AND user_id = ?
                """, String.class, eventId, actorId).stream().findFirst();
    }

    private void insert(String eventId, String userId, String role) {
        jdbc.update("INSERT INTO event_members (event_id, user_id, role) VALUES (?, ?, ?)", eventId, userId, role);
    }

    public record Member(String userId, String displayName, String role) {}
}
