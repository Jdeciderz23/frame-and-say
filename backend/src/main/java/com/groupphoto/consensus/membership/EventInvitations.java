package com.groupphoto.consensus.membership;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class EventInvitations {
    private static final String INVITATIONS = """
            SELECT id, event_id, expires_at, revoked, accepted_by FROM event_invitations
            """;
    private final JdbcClient jdbc;
    private final EventMembership membership;
    private final Duration ttl;
    private final SecureRandom random = new SecureRandom();

    EventInvitations(JdbcClient jdbc, EventMembership membership, @Value("${app.invitations.ttl:PT1H}") Duration ttl) {
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Invitation lifetime must be positive");
        }
        this.jdbc = jdbc;
        this.membership = membership;
        this.ttl = ttl;
    }

    CreatedInvitation create(String eventId, String actorId) {
        membership.requireOrganizer(eventId, actorId);
        String id = UUID.randomUUID().toString();
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        Instant expiresAt = Instant.now().plus(ttl).truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("""
                INSERT INTO event_invitations (id, event_id, created_by, token_digest, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """).params(id, eventId, actorId, digest(token), Timestamp.from(expiresAt)).update();
        return new CreatedInvitation(id, expiresAt, token);
    }

    List<InvitationView> list(String eventId, String actorId) {
        membership.requireOrganizer(eventId, actorId);
        Instant now = Instant.now();
        return jdbc.sql(INVITATIONS + "WHERE event_id = ? ORDER BY expires_at DESC, id")
                .params(eventId).query(EventInvitations::map).list().stream()
                .map(invitation -> invitation.view(now)).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InvitationView revoke(String eventId, String id, String actorId) {
        membership.requireOrganizer(eventId, actorId);
        var invitation = jdbc.sql(INVITATIONS + "WHERE event_id = ? AND id = ? FOR UPDATE")
                .params(eventId, id).query(EventInvitations::map).optional().orElseThrow(EventInvitations::notFound);
        var state = invitation.view(Instant.now());
        if (state.status() == Status.REVOKED) return state;
        if (state.status() == Status.EXPIRED) throw expired();
        if (state.status() == Status.ACCEPTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This invitation was already accepted");
        }
        jdbc.sql("UPDATE event_invitations SET revoked = TRUE WHERE id = ?").params(id).update();
        return new InvitationView(id, invitation.expiresAt(), Status.REVOKED);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AcceptedInvitation accept(String token, String actorId) {
        var invitation = jdbc.sql(INVITATIONS + "WHERE token_digest = ? FOR UPDATE")
                .params(digest(token)).query(EventInvitations::map).optional().orElseThrow(EventInvitations::notFound);
        switch (invitation.view(Instant.now()).status()) {
            case REVOKED -> throw new ResponseStatusException(HttpStatus.CONFLICT, "This invitation was revoked");
            case EXPIRED -> throw expired();
            case ACCEPTED -> {
                if (!actorId.equals(invitation.acceptedBy())) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This invitation was claimed by another account");
                }
            }
            case ACTIVE -> {
                membership.ensureParticipant(invitation.eventId(), actorId);
                jdbc.sql("UPDATE event_invitations SET accepted_by = ? WHERE id = ?")
                        .params(actorId, invitation.id()).update();
            }
        }
        return new AcceptedInvitation(invitation.eventId(), membership.requireMemberRecord(invitation.eventId(), actorId));
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation not found");
    }

    private static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.GONE, "This invitation has expired");
    }

    private static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private static Invitation map(ResultSet row, int index) throws SQLException {
        return new Invitation(row.getString("id"), row.getString("event_id"),
                row.getTimestamp("expires_at").toInstant(), row.getBoolean("revoked"), row.getString("accepted_by"));
    }

    enum Status { ACTIVE, REVOKED, EXPIRED, ACCEPTED }

    record CreatedInvitation(String id, Instant expiresAt, String token) {
        @Override
        public String toString() {
            return "CreatedInvitation[id=" + id + ", expiresAt=" + expiresAt + "]";
        }
    }

    record InvitationView(String id, Instant expiresAt, Status status) {}

    record AcceptedInvitation(String eventId, EventMembership.Member member) {}

    private record Invitation(String id, String eventId, Instant expiresAt, boolean revoked, String acceptedBy) {
        InvitationView view(Instant now) {
            Status status;
            if (revoked) status = Status.REVOKED;
            else if (acceptedBy != null) status = Status.ACCEPTED;
            else if (!now.isBefore(expiresAt)) status = Status.EXPIRED;
            else status = Status.ACTIVE;
            return new InvitationView(id, expiresAt, status);
        }
    }
}
