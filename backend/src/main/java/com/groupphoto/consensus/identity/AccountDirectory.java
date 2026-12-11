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
    private static final int MAX_DISPLAY_NAME_LENGTH = 100;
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

    String oidcUserId(String issuer, String subject, String profileName) {
        String displayName = normalizedName(profileName);
        String digest = identityDigest(issuer, subject);
        var existing = findOidcUser(digest);
        if (existing.isPresent()) return refreshDisplayName(existing.get(), displayName);

        String userId = UUID.randomUUID().toString();
        String initialName = displayName == null ? "成员 " + userId.substring(0, 8) : displayName;
        try {
            jdbc.sql("INSERT INTO oidc_accounts (user_id, identity_digest, display_name) VALUES (?, ?, ?)")
                    .params(userId, digest, initialName).update();
            return userId;
        } catch (DuplicateKeyException conflict) {
            // Another session may create the same account between the lookup and insert.
            return refreshDisplayName(findOidcUser(digest).orElseThrow(() -> conflict), displayName);
        }
    }

    private String refreshDisplayName(OidcAccount account, String displayName) {
        if (displayName != null && !displayName.equals(account.displayName())) {
            jdbc.sql("UPDATE oidc_accounts SET display_name = ? WHERE user_id = ?")
                    .params(displayName, account.userId()).update();
        }
        return account.userId();
    }

    private Optional<OidcAccount> findOidcUser(String digest) {
        return jdbc.sql("SELECT user_id, display_name FROM oidc_accounts WHERE identity_digest = ?")
                .params(digest).query((row, index) -> new OidcAccount(row.getString("user_id"),
                        row.getString("display_name"))).optional();
    }

    private static String normalizedName(String profileName) {
        if (profileName == null || profileName.isBlank()) return null;
        String name = profileName.strip();
        if (name.length() <= MAX_DISPLAY_NAME_LENGTH) return name;
        int end = MAX_DISPLAY_NAME_LENGTH;
        if (Character.isHighSurrogate(name.charAt(end - 1))) end--;
        return name.substring(0, end);
    }

    private static String identityDigest(String issuer, String subject) {
        try {
            byte[] identity = (issuer + "\0" + subject).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(identity));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private record OidcAccount(String userId, String displayName) {}
}
