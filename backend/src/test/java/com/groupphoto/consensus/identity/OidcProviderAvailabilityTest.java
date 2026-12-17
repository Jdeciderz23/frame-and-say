package com.groupphoto.consensus.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "app.oidc.enabled=true", "app.oidc.client-secret=fixture-only",
        "spring.datasource.url=jdbc:h2:mem:oidc_discovery_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OidcProviderAvailabilityTest {
    private static final AtomicBoolean AVAILABLE = new AtomicBoolean();
    private static final AtomicInteger DISCOVERY_REQUESTS = new AtomicInteger();
    private static final HttpServer PROVIDER = provider();
    private static final String ISSUER = "http://127.0.0.1:" + PROVIDER.getAddress().getPort() + "/fixture";

    @Autowired
    private MockMvc mvc;

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry registry) {
        registry.add("app.oidc.issuer", () -> ISSUER);
    }

    @AfterAll
    static void stopProvider() {
        PROVIDER.stop(0);
    }

    @Test
    void startsWithoutDiscoveryAndLetsTheBrowserRetryWhenDiscoveryRecovers() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk());
        assertThat(DISCOVERY_REQUESTS.get()).isZero();
        mvc.perform(get("/oauth2/authorization/frame")).andExpect(status().isFound())
                .andExpect(redirectedUrl("http://127.0.0.1:5173/events?login=failed"));
        assertThat(DISCOVERY_REQUESTS.get()).isEqualTo(1);
        mvc.perform(get("/api/health")).andExpect(status().isOk());

        AVAILABLE.set(true);
        var redirect = mvc.perform(get("/oauth2/authorization/frame")).andExpect(status().isFound())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(redirect).startsWith(ISSUER + "/authorize?").contains("code_challenge_method=S256");
        assertThat(DISCOVERY_REQUESTS.get()).isEqualTo(2);
    }

    private static HttpServer provider() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/fixture/.well-known/openid-configuration", request -> {
                DISCOVERY_REQUESTS.incrementAndGet();
                try (request) {
                    if (!AVAILABLE.get()) {
                        request.sendResponseHeaders(503, -1);
                        return;
                    }
                    byte[] body = """
                            {"issuer":"%1$s","authorization_endpoint":"%1$s/authorize","token_endpoint":"%1$s/token",
                             "jwks_uri":"%1$s/jwks","response_types_supported":["code"],"subject_types_supported":["public"],
                             "id_token_signing_alg_values_supported":["RS256"]}
                            """.formatted(ISSUER).getBytes(StandardCharsets.UTF_8);
                    request.getResponseHeaders().add("Content-Type", "application/json");
                    request.sendResponseHeaders(200, body.length);
                    request.getResponseBody().write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
