package com.groupphoto.consensus.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AccountDirectory {
    private final JdbcClient jdbc;
    private final BootstrapActors bootstrap;

    AccountDirectory(JdbcClient jdbc, BootstrapActors bootstrap) {
        this.jdbc = jdbc;
        this.bootstrap = bootstrap;
    }

    public boolean isProvisioned(String userId) {
        return bootstrap.isProvisioned(userId) || jdbc.sql("SELECT user_id FROM oidc_accounts WHERE user_id = ?")
                .params(userId).query(String.class).optional().filter(userId::equals).isPresent();
    }

    String oidcUserId(String issuer, String subject) {
        String digest = identityDigest(issuer, subject);
        var existing = findOidcUser(digest);
        if (existing.isPresent()) return existing.get();

        String userId = UUID.randomUUID().toString();
        try {
            jdbc.sql("INSERT INTO oidc_accounts (user_id, identity_digest) VALUES (?, ?)")
                    .params(userId, digest).update();
            return userId;
        } catch (DuplicateKeyException conflict) {
            // Another session may create the same account between the lookup and insert.
            return findOidcUser(digest).orElseThrow(() -> conflict);
        }
    }

    private Optional<String> findOidcUser(String digest) {
        return jdbc.sql("SELECT user_id FROM oidc_accounts WHERE identity_digest = ?")
                .params(digest).query(String.class).optional();
    }

    private static String identityDigest(String issuer, String subject) {
        try {
            byte[] identity = (issuer + "\0" + subject).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }
}
