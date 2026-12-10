package com.groupphoto.consensus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:oidc_accounts_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@ActiveProfiles("test")
class AccountDirectoryIntegrationTest {
    private static final String ISSUER = "https://id.example.test/realm";

    @Autowired
    private AccountDirectory accounts;

    @Test
    void mapsTheExactIssuerAndSubjectToOneInternalAccount() {
        String a = accounts.oidcUserId(ISSUER, "subject-A");
        assertThat(accounts.oidcUserId(ISSUER, "subject-A")).isEqualTo(a);
        assertThat(accounts.oidcUserId(ISSUER, "subject-a")).isNotEqualTo(a);
        assertThat(accounts.oidcUserId(ISSUER + "-other", "subject-A")).isNotEqualTo(a);
        assertThat(accounts.isProvisioned(a)).isTrue();
        assertThat(accounts.isProvisioned("subject-A")).isFalse();
    }

    @Test
    void simultaneousFirstSignInsKeepOneAccount() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return accounts.oidcUserId(ISSUER, "first-sign-in");
            });
            var second = workers.submit(() -> {
                start.await();
                return accounts.oidcUserId(ISSUER, "first-sign-in");
            });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
        }
    }
}
