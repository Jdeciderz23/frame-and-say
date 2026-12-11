package com.groupphoto.consensus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.groupphoto.consensus.membership.EventMembership;
import com.groupphoto.consensus.membership.EventMembership.Member;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:oidc_accounts_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class AccountDirectoryIntegrationTest {
    private static final String ISSUER = "https://id.example.test/realm";

    @Autowired
    private AccountDirectory accounts;
    @Autowired
    private EventMembership members;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void mapsTheExactIssuerAndSubjectToOneInternalAccount() {
        String a = accounts.oidcUserId(ISSUER, "subject-A", "Fixture");
        assertThat(accounts.oidcUserId(ISSUER, "subject-A", "Updated fixture")).isEqualTo(a);
        assertThat(accounts.oidcUserId(ISSUER, "subject-a", "Fixture")).isNotEqualTo(a);
        assertThat(accounts.oidcUserId(ISSUER + "-other", "subject-A", "Fixture")).isNotEqualTo(a);
        assertThat(accounts.isProvisioned(a)).isTrue();
        assertThat(accounts.isProvisioned("subject-A")).isFalse();
    }

    @Test
    @Transactional
    void listsProfileNamesAndPreservesLegacyAndUnnamedMembers() {
        String a = accounts.oidcUserId(ISSUER, "named-member", "  Fixture A  ");
        String b = accounts.oidcUserId(ISSUER, "unnamed-member", " ");
        String event = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO events (id, name) VALUES (?, ?)", event, "Test roster");
        members.addOrganizer(event, a);
        members.addParticipant(event, a, b);
        jdbc.update("INSERT INTO event_members (event_id, user_id, role) VALUES (?, ?, ?)",
                event, "participant", "PARTICIPANT");

        assertThat(members.list(event, a)).containsExactlyInAnyOrder(
                new Member(a, "Fixture A", "ORGANIZER"),
                new Member(b, "成员 " + b.substring(0, 8), "PARTICIPANT"),
                new Member("participant", "participant", "PARTICIPANT"));
        assertThat(accounts.oidcUserId(ISSUER, "named-member", "Updated A")).isEqualTo(a);
        assertThat(accounts.oidcUserId(ISSUER, "named-member", null)).isEqualTo(a);
        assertThat(members.list(event, a)).contains(new Member(a, "Updated A", "ORGANIZER"));
    }

    @Test
    @Transactional
    void storesLongUnicodeProfileNamesWithoutSplittingCharacters() {
        String prefix = "名".repeat(99);
        String userId = accounts.oidcUserId(ISSUER, "long-name", prefix + "🙂");
        String savedName = jdbc.queryForObject(
                "SELECT display_name FROM oidc_accounts WHERE user_id = ?", String.class, userId);
        assertThat(savedName).isEqualTo(prefix);
    }

    @Test
    void simultaneousFirstSignInsKeepOneAccount() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return accounts.oidcUserId(ISSUER, "first-sign-in", "Fixture");
            });
            var second = workers.submit(() -> {
                start.await();
                return accounts.oidcUserId(ISSUER, "first-sign-in", "Fixture");
            });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
        }
    }
}
