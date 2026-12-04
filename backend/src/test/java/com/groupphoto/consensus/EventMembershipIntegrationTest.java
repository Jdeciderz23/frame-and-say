package com.groupphoto.consensus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.groupphoto.consensus.identity.BootstrapActors;
import com.groupphoto.consensus.support.SyntheticActors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:event_membership_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        SyntheticActors.ORGANIZER_PROPERTY,
        SyntheticActors.PARTICIPANT_PROPERTY
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EventMembershipIntegrationTest {
    private static final String ORGANIZER = SyntheticActors.ORGANIZER;
    private static final String PARTICIPANT = SyntheticActors.PARTICIPANT;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @MockitoSpyBean
    private BootstrapActors actors;

    @Test
    void revokesUnusedInvitationAndLeavesTheMemberListUnchanged() throws Exception {
        String event = createEvent("Revocable activity", 3);
        String otherEvent = createEvent("Other invitation activity", 3);
        String invitations = "/api/events/" + event + "/invitations";
        var invite = createInvitation(invitations);
        String id = invite.required("id").asText();
        String token = invite.required("token").asText();
        assertThat(jdbc.queryForObject("SELECT token_digest FROM event_invitations WHERE id = ?", String.class, id))
                .hasSize(64).isNotEqualTo(token);
        mvc.perform(post(invitations).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/events/" + otherEvent + "/invitations/" + id)
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isNotFound());
        mvc.perform(delete(invitations + "/" + id).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
        mvc.perform(get(invitations).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("REVOKED"))
                .andExpect(jsonPath("$[0].token").doesNotExist());
        acceptInvitation(token, PARTICIPANT).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This invitation was revoked"));
        mvc.perform(get("/api/events/" + event + "/members").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void acceptsTwiceAsTheSameParticipantAndRejectsExpiredAndRedeemedLinksForAnotherAccount() throws Exception {
        String event = createEvent("Invitation activity", 4);
        String invitations = "/api/events/" + event + "/invitations";
        var expired = createInvitation(invitations);
        jdbc.update("UPDATE event_invitations SET expires_at = '2000-01-01 00:00:00' WHERE id = ?",
                expired.required("id").asText());
        String third = syntheticActor("recipient-d");
        acceptInvitation(expired.required("token").asText(), third).andExpect(status().isGone())
                .andExpect(jsonPath("$.detail").value("This invitation has expired"));

        var current = createInvitation(invitations);
        String token = current.required("token").asText();
        for (int attempt = 0; attempt < 2; attempt++) {
            acceptInvitation(token, PARTICIPANT).andExpect(status().isOk())
                    .andExpect(jsonPath("$.eventId").value(event))
                    .andExpect(jsonPath("$.member.userId").value("participant"))
                    .andExpect(jsonPath("$.member.role").value("PARTICIPANT"));
        }
        acceptInvitation(token, third).andExpect(status().isUnprocessableEntity());
        mvc.perform(delete(invitations + "/" + current.required("id").asText())
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/events/" + event + "/members").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].userId").value("participant"))
                .andExpect(jsonPath("$[1].role").value("PARTICIPANT"))
                .andExpect(jsonPath("$[?(@.userId == 'recipient-d')]").isEmpty());
    }

    @Test
    void concurrentClaimKeepsOneRecipientAndRejectsClientAssignedRoles() throws Exception {
        String event = createEvent("Concurrent invitation activity", 4);
        String token = createInvitation("/api/events/" + event + "/invitations").required("token").asText();
        String third = syntheticActor("recipient-d");
        mvc.perform(post("/api/invitations/accept").header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.createObjectNode().put("token", token).put("role", "ORGANIZER").toString()))
                .andExpect(status().isBadRequest());
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return acceptInvitation(token, PARTICIPANT).andReturn().getResponse().getStatus();
            });
            var second = workers.submit(() -> {
                start.await();
                return acceptInvitation(token, third).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 422);
        }
        mvc.perform(get("/api/events/" + event + "/members").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].role").value("PARTICIPANT"));
    }

    private String syntheticActor(String id) {
        String token = id + "_invitation_integration_test_token";
        doReturn(new DefaultOAuth2AuthenticatedPrincipal(id, Map.of("sub", id), List.of()))
                .when(actors).introspect(token);
        return "Bearer " + token;
    }

    private JsonNode createInvitation(String path) throws Exception {
        return json.readTree(mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private ResultActions acceptInvitation(String token, String bearer) throws Exception {
        return mvc.perform(post("/api/invitations/accept").header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.createObjectNode().put("token", token).toString()));
    }

    @Test
    void retryUsesTheFirstCreationEvenWhileItsTransactionIsPending() throws Exception {
        String key = UUID.randomUUID().toString();
        var inserted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var retryStarted = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var original = workers.submit(() -> transactions.execute(tx -> {
                try {
                    String id = keyedEvent(ORGANIZER, key, "pending creation", 201);
                    inserted.countDown();
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Commit was not released");
                    return id;
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }));
            try {
                assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
                mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                        .andExpect(jsonPath("$[?(@.name == 'pending creation')]").isEmpty());
                var retry = workers.submit(() -> {
                    retryStarted.countDown();
                    return keyedEvent(ORGANIZER, key, "pending creation", 201);
                });
                assertThat(retryStarted.await(5, TimeUnit.SECONDS)).isTrue();
                release.countDown();
                String eventId = original.get(10, TimeUnit.SECONDS);
                assertThat(retry.get(10, TimeUnit.SECONDS)).isEqualTo(eventId);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM events WHERE name = ?", Integer.class,
                        "pending creation")).isEqualTo(1);
                keyedEvent(ORGANIZER, key, "changed input", 409);
                assertThat(keyedEvent(PARTICIPANT, key, "another member", 201)).isNotEqualTo(eventId);
            } finally {
                release.countDown();
            }
        }
    }

    private String keyedEvent(String token, String key, String name, int expectedStatus) throws Exception {
        String body = mvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, token)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content(json.createObjectNode().put("name", name).toString()))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return json.readTree(body).path("id").asText();
    }

    @Test
    void requiresBearerAndRejectsTheClientSupplyingAnActor() throws Exception {
        mvc.perform(get("/api/events"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, "Bearer definitely_invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Group trip","actorId":"organizer"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void createsOwnerAtomicallyAndScopesEventAccessToMembers() throws Exception {
        String eventId = createEvent("Studio", 3);
        assertThat(jdbc.queryForObject("SELECT role FROM event_members WHERE event_id = ? AND user_id = ?",
                String.class, eventId, "organizer")).isEqualTo("ORGANIZER");

        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + eventId + "')].name").value("Studio"));
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + eventId + "')]").isEmpty());
        mvc.perform(get("/api/events/{id}/members", eventId).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403));

        addMember(eventId, PARTICIPANT, "participant", 403);
        addMember(eventId, ORGANIZER, "unprovisioned", 404);
        addMember(eventId, ORGANIZER, "participant", 204);
        addMember(eventId, ORGANIZER, "participant", 204);
        addMember(eventId, ORGANIZER, "organizer", 204);
        addMember(eventId, PARTICIPANT, "organizer", 403);

        mvc.perform(get("/api/events/{id}/members", eventId).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].role").value("ORGANIZER"))
                .andExpect(jsonPath("$[1].userId").value("participant"))
                .andExpect(jsonPath("$[1].role").value("PARTICIPANT"));
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + eventId + "')].name").value("Studio"));
    }

    @Test
    void listsDisplayNamesAndRolesOnlyForMembersOfTheRequestedEvent() throws Exception {
        String outsiderId = "other-activity-member";
        String outsiderToken = "other_member_integration_test_only_token";
        doReturn(new DefaultOAuth2AuthenticatedPrincipal(outsiderId, Map.of("sub", outsiderId), List.of()))
                .when(actors).introspect(outsiderToken);
        String outsider = "Bearer " + outsiderToken;

        String shared = createEvent("Shared activity", 2);
        addMember(shared, ORGANIZER, SyntheticActors.PARTICIPANT_ID, 204);
        String other = keyedEvent(outsider, UUID.randomUUID().toString(), "Other activity", 201);

        String expected = """
                [
                    { "userId": "organizer", "displayName": "organizer", "role": "ORGANIZER" },
                    { "userId": "participant", "displayName": "participant", "role": "PARTICIPANT" }
                ]
                """;
        for (String member : List.of(ORGANIZER, PARTICIPANT)) {
            mvc.perform(get("/api/events/{id}/members", shared).header(HttpHeaders.AUTHORIZATION, member))
                    .andExpect(status().isOk())
                    .andExpect(content().json(expected, JsonCompareMode.STRICT));
        }
        mvc.perform(get("/api/events/{id}/members", other).header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(outsiderId))
                .andExpect(jsonPath("$[0].role").value("ORGANIZER"));
        mvc.perform(get("/api/events/{id}/members", shared).header(HttpHeaders.AUTHORIZATION, outsider))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.members").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());
    }

    @Test
    void enforcesEventNameBoundaries() throws Exception {
        assertCreationRejected("   ", 3);

        String longestName = "秋".repeat(80);
        String eventId = createEvent(longestName, 3);
        assertThat(jdbc.queryForObject("SELECT name FROM events WHERE id = ?", String.class, eventId))
                .isEqualTo(longestName);

        assertCreationRejected(longestName + "游", 3);
    }

    @Test
    void trimsOuterSpacesAndPreservesConsecutiveInnerSpaces() throws Exception {
        String eventId = createEvent(" 秋游  合照 ", 3);
        assertThat(jdbc.queryForObject("SELECT name FROM events WHERE id = ?", String.class, eventId))
                .isEqualTo("秋游  合照");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void storesDesiredPhotoCountAtEitherLimit(int count) throws Exception {
        String eventId = createEvent("秋游", count);
        assertThat(jdbc.queryForObject("SELECT desired_photo_count FROM events WHERE id = ?", Integer.class, eventId))
                .isEqualTo(count);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 101})
    void rejectsDesiredPhotoCountOutsideTheLimits(int count) throws Exception {
        assertCreationRejected("秋游", count);
    }

    private void assertCreationRejected(String name, int desiredPhotoCount) throws Exception {
        Long countBefore = jdbc.queryForObject("SELECT COUNT(*) FROM events", Long.class);
        postEvent(name, desiredPhotoCount).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM events", Long.class)).isEqualTo(countBefore);
    }

    @Test
    void onlyTheOrganizerOfThisEventCanSetItsTarget() throws Exception {
        String eventId = createEvent("秋游", 3);
        String targetPath = "/api/events/" + eventId + "/selection-target";
        mvc.perform(put(targetPath).contentType(MediaType.APPLICATION_JSON).content("{\"desiredPhotoCount\":4}"))
                .andExpect(status().isUnauthorized());
        putTarget(eventId, PARTICIPANT, "{\"desiredPhotoCount\":2}").andExpect(status().isForbidden());
        addMember(eventId, ORGANIZER, "participant", 204);

        putTarget(eventId, ORGANIZER, "{\"desiredPhotoCount\":4}").andExpect(status().isNoContent());
        putTarget(eventId, PARTICIPANT, "{\"desiredPhotoCount\":2}").andExpect(status().isForbidden());
        String item = "$[?(@.id == '" + eventId + "')]";
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(jsonPath(item + ".memberRole").value("ORGANIZER"))
                .andExpect(jsonPath(item + ".desiredPhotoCount").value(4));
        mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(jsonPath(item + ".memberRole").value("PARTICIPANT"))
                .andExpect(jsonPath(item + ".desiredPhotoCount").value(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"desiredPhotoCount\":null}", "{\"desiredPhotoCount\":0}",
            "{\"desiredPhotoCount\":101}", "{\"desiredPhotoCount\":1.5}"})
    void rejectsInvalidTargetUpdatesWithoutChangingTheStoredValue(String body) throws Exception {
        String eventId = createEvent("目标边界", 3);
        putTarget(eventId, ORGANIZER, body).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT desired_photo_count FROM events WHERE id = ?", Integer.class, eventId))
                .isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void acceptsEitherLimitAndRepeatedTargetUpdates(int count) throws Exception {
        String eventId = createEvent("目标边界", 3);
        String body = json.createObjectNode().put("desiredPhotoCount", count).toString();
        putTarget(eventId, ORGANIZER, body).andExpect(status().isNoContent());
        putTarget(eventId, ORGANIZER, body).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("SELECT desired_photo_count FROM events WHERE id = ?", Integer.class, eventId))
                .isEqualTo(count);
    }

    private ResultActions putTarget(String eventId, String token, String body) throws Exception {
        return mvc.perform(put("/api/events/{id}/selection-target", eventId)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions postEvent(String name, int desiredPhotoCount) throws Exception {
        return mvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("name", name).put("desiredPhotoCount", desiredPhotoCount).toString()));
    }

    private String createEvent(String name, int desiredPhotoCount) throws Exception {
        String response = postEvent(name, desiredPhotoCount)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(jsonPath("$.desiredPhotoCount").value(desiredPhotoCount))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).required("id").asText();
    }

    private void addMember(String eventId, String token, String userId, int expectedStatus) throws Exception {
        mvc.perform(post("/api/events/{id}/members", eventId).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.createObjectNode().put("userId", userId).toString()))
                .andExpect(status().is(expectedStatus));
    }
}
