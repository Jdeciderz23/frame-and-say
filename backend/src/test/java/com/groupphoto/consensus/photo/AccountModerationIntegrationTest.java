package com.groupphoto.consensus.photo;

import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.groupphoto.consensus.identity.BootstrapActors;
import com.groupphoto.consensus.support.SyntheticActors;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:moderation_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.admin.user-ids=moderator",
        SyntheticActors.ORGANIZER_PROPERTY,
        SyntheticActors.PARTICIPANT_PROPERTY
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccountModerationIntegrationTest {
    @TempDir
    static Path storage;

    @DynamicPropertySource
    static void photoDirectory(DynamicPropertyRegistry registry) {
        registry.add("app.photo.root", () -> storage.toString());
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @MockitoSpyBean
    private BootstrapActors actors;

    @Test
    void suspendsAnAccountAndKeepsTheAdministratorOutsideTheActivity() throws Exception {
        String moderatorToken = "moderator_integration_test_only_token";
        String moderator = "Bearer " + moderatorToken;
        doReturn(new DefaultOAuth2AuthenticatedPrincipal("moderator", Map.of("sub", "moderator"), List.of()))
                .when(actors).introspect(moderatorToken);
        String organizer = SyntheticActors.ORGANIZER;
        String participant = SyntheticActors.PARTICIPANT;
        String event = json.readTree(mvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, organizer)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name":"Account moderation test"}
                                """))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).required("id").asText();
        String root = "/api/events/" + event;
        mvc.perform(post(root + "/members").header(HttpHeaders.AUTHORIZATION, organizer)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"userId":"participant"}
                                """))
                .andExpect(status().isNoContent());
        String thumbnail = json.readTree(mvc.perform(multipart(root + "/photos")
                        .file(new MockMultipartFile("file", "fixture.png", "image/png", SyntheticImages.image("png", 16, 16)))
                        .header(HttpHeaders.AUTHORIZATION, organizer))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .required("thumbnailUrl").asText();
        mvc.perform(get(thumbnail).header(HttpHeaders.AUTHORIZATION, participant)).andExpect(status().isOk());
        mvc.perform(get(thumbnail).header(HttpHeaders.AUTHORIZATION, moderator)).andExpect(status().isForbidden());

        String suspension = "/api/admin/accounts/participant/suspension";
        mvc.perform(put(suspension)).andExpect(status().isUnauthorized());
        mvc.perform(put(suspension).header(HttpHeaders.AUTHORIZATION, organizer).header("X-Actor-Id", "moderator"))
                .andExpect(status().isForbidden());
        mvc.perform(get(suspension).header(HttpHeaders.AUTHORIZATION, organizer)).andExpect(status().isForbidden());
        String result = mvc.perform(put(suspension).header(HttpHeaders.AUTHORIZATION, moderator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetUserId").value("participant"))
                .andExpect(jsonPath("$.actorUserId").value("moderator"))
                .andExpect(jsonPath("$.action").value("SUSPEND"))
                .andExpect(jsonPath("$.result").value("SUSPENDED"))
                .andExpect(jsonPath("$.occurredAt").isString()).andReturn().getResponse().getContentAsString();
        mvc.perform(put(suspension).header(HttpHeaders.AUTHORIZATION, moderator))
                .andExpect(status().isOk()).andExpect(content().json(result, JsonCompareMode.STRICT));
        mvc.perform(get(suspension).header(HttpHeaders.AUTHORIZATION, moderator))
                .andExpect(status().isOk()).andExpect(content().json(result, JsonCompareMode.STRICT));
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, participant)).andExpect(status().isForbidden());
        mvc.perform(get(thumbnail).header(HttpHeaders.AUTHORIZATION, participant)).andExpect(status().isForbidden());
        mvc.perform(get(thumbnail).header(HttpHeaders.AUTHORIZATION, moderator)).andExpect(status().isForbidden());
        mvc.perform(get(thumbnail).header(HttpHeaders.AUTHORIZATION, organizer)).andExpect(status().isOk());
        mvc.perform(get("/api/health").header(HttpHeaders.AUTHORIZATION, participant)).andExpect(status().isOk());
    }
}
