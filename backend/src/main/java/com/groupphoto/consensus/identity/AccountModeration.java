package com.groupphoto.consensus.identity;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountModeration {
    private final JdbcClient jdbc;
    private final AccountDirectory accounts;
    private final Set<String> admins;

    AccountModeration(JdbcClient jdbc, AccountDirectory accounts, @Value("${app.admin.user-ids:}") String adminIds) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.admins = Arrays.stream(adminIds.split(",")).map(String::strip).filter(id -> !id.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isSuspended(String userId) {
        return jdbc.sql("SELECT target_user_id FROM account_suspensions WHERE target_user_id = ?")
                .params(userId).query(String.class).optional().isPresent();
    }

    Suspension suspend(String actorId, String targetId) {
        requireAdmin(actorId);
        if (admins.contains(targetId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only ordinary accounts can be suspended");
        }
        if (!accounts.isProvisioned(targetId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        }
        try {
            jdbc.sql("""
                    INSERT INTO account_suspensions (target_user_id, actor_user_id, action, result, occurred_at)
                    VALUES (?, ?, 'SUSPEND', 'SUSPENDED', ?)
                    """).params(targetId, actorId, Timestamp.from(Instant.now())).update();
        } catch (DuplicateKeyException ignored) {
            // A repeated request only returns the original suspension and its author.
        }
        return requireSuspension(targetId);
    }

    Suspension read(String actorId, String targetId) {
        requireAdmin(actorId);
        return requireSuspension(targetId);
    }

    private void requireAdmin(String actorId) {
        if (!admins.contains(actorId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "System administrator permission is required");
        }
    }

    private Suspension requireSuspension(String targetId) {
        return jdbc.sql("""
                SELECT target_user_id, actor_user_id, action, result, occurred_at
                FROM account_suspensions WHERE target_user_id = ?
                """).params(targetId).query((row, index) -> new Suspension(row.getString("target_user_id"),
                row.getString("actor_user_id"), row.getString("action"), row.getString("result"),
                row.getTimestamp("occurred_at").toInstant())).optional().orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Account suspension not found"));
    }

    record Suspension(String targetUserId, String actorUserId, String action, String result, Instant occurredAt) {}
}
