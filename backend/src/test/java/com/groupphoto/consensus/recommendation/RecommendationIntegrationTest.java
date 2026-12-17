package com.groupphoto.consensus.recommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.membership.EventMembership;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.flywaydb.core.Flyway;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 端到端核对推荐契约、四候选重算不改活动目标与已确认清单、并发生成串行化以及 V9→V10→V11 迁移升级（#102、#36、#37、#38）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:recommendation_integration;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.bootstrap.organizer-token=recommendation_organizer_test_only_token",
        "app.bootstrap.participant-token=recommendation_participant_test_only_token"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecommendationIntegrationTest {
    private static final String ORGANIZER = "Bearer recommendation_organizer_test_only_token";
    private static final String PARTICIPANT = "Bearer recommendation_participant_test_only_token";

    @TempDir
    static Path storage;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.photo.root", () -> storage.toString());
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private EventMembership membership;

    @Test
    void fourCandidateFlowPreservesSavedTargetAndConfirmedSelectionAndExposesStaleRead() throws Exception {
        String eventId = createEventWithParticipant("Four-candidate contract check", 3);
        Photo allowedOne = upload(eventId);
        Photo allowedTwo = upload(eventId);
        Photo pending = upload(eventId);
        Photo denied = upload(eventId);
        for (Photo photo : List.of(allowedOne, allowedTwo, pending, denied)) {
            confirmRoster(photo, 0, "participant");
        }
        decide(allowedOne, 1, Purpose.INTERNAL_SHARE, "ALLOW");
        decide(allowedTwo, 1, Purpose.INTERNAL_SHARE, "ALLOW");
        decide(denied, 1, Purpose.INTERNAL_SHARE, "DENY");
        score(allowedOne, ORGANIZER, 1);
        score(allowedOne, PARTICIPANT, 0);
        score(allowedTwo, ORGANIZER, 0);
        score(allowedTwo, PARTICIPANT, 1);
        score(denied, ORGANIZER, 1);
        score(denied, PARTICIPANT, 1);

        // 先确认一份群内清单，用于验证后续修改本次推荐目标并重算不会改动已确认清单。
        JsonNode confirmedBefore = confirmSelection(eventId, Purpose.INTERNAL_SHARE, allowedOne, allowedTwo);

        // 1. 发起人尚未生成该用途推荐时，普通成员只读返回 404 Problem。
        mvc.perform(get("/api/events/{event}/selections", eventId)
                        .param("purpose", Purpose.INTERNAL_SHARE.name())
                        .header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 2. 发起人按活动目标 3 张生成：选 2、缺 1、授权受限 2，最低效用 1、总效用 2。
        JsonNode firstGenerated = body(recommend(eventId, ORGANIZER, 3, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("INTERNAL_SHARE"))
                .andExpect(jsonPath("$.requestedCount").value(3))
                .andExpect(jsonPath("$.complete").value(false))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.selectedPhotoVersionIds.length()").value(2))
                .andExpect(jsonPath("$.metrics.eligiblePhotoCount").value(2))
                .andExpect(jsonPath("$.metrics.minimumMemberUtility").value(1.0))
                .andExpect(jsonPath("$.metrics.totalMemberUtility").value(2.0))
                .andExpect(jsonPath("$.reasons[?(@.code == 'AUTHORIZATION_REQUIRED')].photoCount")
                        .value(Matchers.contains(2)))
                .andExpect(jsonPath("$.reasons[?(@.code == 'INSUFFICIENT_CANDIDATES')].photoCount")
                        .value(Matchers.contains(1))));
        assertThat(firstGenerated.toString()).doesNotContain(pending.versionId(), denied.versionId(), "participant", "organizer");

        // 3. 普通成员只读查回同一份推荐汇总，且不能调用 POST 生成。
        JsonNode memberReadFirst = body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk()));
        assertThat(memberReadFirst).isEqualTo(firstGenerated);
        recommend(eventId, PARTICIPANT, 2, Purpose.INTERNAL_SHARE).andExpect(status().isForbidden());

        // 4. 发起人用临时目标 2 张（≠ 活动默认值 3）重算：同一两张组合与顺序变为完整，仅保留被排除的授权受限计数。
        JsonNode recalculated = body(recommend(eventId, ORGANIZER, 2, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestedCount").value(2))
                .andExpect(jsonPath("$.complete").value(true))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.reasons.length()").value(1))
                .andExpect(jsonPath("$.reasons[?(@.code == 'AUTHORIZATION_REQUIRED')].photoCount")
                        .value(Matchers.contains(2)))
                .andExpect(jsonPath("$.reasons[?(@.code == 'INSUFFICIENT_CANDIDATES')]").isEmpty())
                .andExpect(jsonPath("$.metrics.eligiblePhotoCount").value(2))
                .andExpect(jsonPath("$.metrics.minimumMemberUtility").value(1.0))
                .andExpect(jsonPath("$.metrics.totalMemberUtility").value(2.0)));
        assertThat(recalculated.path("selectedPhotoVersionIds")).isEqualTo(firstGenerated.path("selectedPhotoVersionIds"));

        // 核对活动已保存的目标张数仍为 3，已确认清单保持原值。
        JsonNode events = body(mvc.perform(get("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()));
        JsonNode currentEvent = findById(events, eventId);
        assertThat(currentEvent.path("desiredPhotoCount").asInt()).isEqualTo(3);

        JsonNode confirmedAfter = body(mvc.perform(get("/api/events/{event}/confirmed-selections", eventId)
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()));
        assertThat(confirmedAfter).hasSize(1);
        assertThat(confirmedAfter.get(0).path("selectionId")).isEqualTo(confirmedBefore.path("selectionId"));
        assertThat(confirmedAfter.get(0).path("items")).isEqualTo(confirmedBefore.path("items"));

        // 成员只读查回的是最新生成的临时目标 2 的结果，且另一用途 PUBLIC_POST 保持独立 404，非法用途返回 400。
        JsonNode memberReadUpdated = body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk()));
        assertThat(memberReadUpdated).isEqualTo(recalculated);
        readSelection(eventId, PARTICIPANT, Purpose.PUBLIC_POST).andExpect(status().isNotFound());
        mvc.perform(get("/api/events/{event}/selections", eventId)
                        .param("purpose", "INVALID_PURPOSE")
                        .header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isBadRequest());

        // 5. 成员撤回许可后重读，识别为 stale=true 且保留原推荐汇总。
        decide(allowedOne, 1, Purpose.INTERNAL_SHARE, "DENY");
        JsonNode staleRead = body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.requestedCount").value(2))
                .andExpect(jsonPath("$.complete").value(true))
                .andExpect(jsonPath("$.metrics.minimumMemberUtility").value(1.0))
                .andExpect(jsonPath("$.metrics.totalMemberUtility").value(2.0)));
        assertThat(staleRead.path("selectedPhotoVersionIds")).isEqualTo(recalculated.path("selectedPhotoVersionIds"));
    }

    @Test
    void memberJoiningAfterTheRosterReadOnlyAffectsTheNextGeneration() throws Exception {
        String eventId = createEvent("Joining during recommendation", 1);
        Photo photo = upload(eventId);
        confirmRoster(photo, 0);
        score(photo, ORGANIZER, 1);

        // 固定交错顺序，在真实成员查询与评分查询之间用另一个连接完成入组及评分。
        doAnswer(call -> {
            var snapshot = call.callRealMethod();
            try (var worker = Executors.newSingleThreadExecutor()) {
                worker.submit(() -> {
                    addParticipant(eventId);
                    score(photo, PARTICIPANT, -1);
                    return null;
                }).get(10, TimeUnit.SECONDS);
            }
            return snapshot;
        }).doCallRealMethod().when(membership).list(eventId, "organizer");

        JsonNode first = body(recommend(eventId, ORGANIZER, 1, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.minimumMemberUtility").value(1.0))
                .andExpect(jsonPath("$.metrics.totalMemberUtility").value(1.0)));
        assertThat(body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk()))).isEqualTo(first);

        recommend(eventId, ORGANIZER, 1, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.minimumMemberUtility").value(-1.0))
                .andExpect(jsonPath("$.metrics.totalMemberUtility").value(0.0));
    }

    @Test
    void onlyEventMembersCanReadTheGeneratedSnapshotIncludingOriginalReasonOrder() throws Exception {
        String eventId = createEvent("Mixed exclusion reasons", 1);
        upload(eventId); // 名单尚未确认
        Photo pending = upload(eventId);
        confirmRoster(pending, 0, "organizer"); // 尚未授权
        JsonNode generated = body(recommend(eventId, ORGANIZER, 1, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reasons.length()").value(3)));

        mvc.perform(get("/api/events/{event}/selections", eventId)).andExpect(status().isUnauthorized());
        readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE).andExpect(status().isForbidden());
        addParticipant(eventId);
        assertThat(body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk()))).isEqualTo(generated);
        upload(eventId);
        readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stale").value(true));
    }

    @Test
    void concurrentGenerationsSerializeAndLeaveOneConsistentRecommendationForMembers() throws Exception {
        String eventId = createEventWithParticipant("Concurrent recommendation check", 3);
        Photo allowedOne = upload(eventId);
        Photo allowedTwo = upload(eventId);
        confirmRoster(allowedOne, 0, "participant");
        confirmRoster(allowedTwo, 0, "participant");
        decide(allowedOne, 1, Purpose.INTERNAL_SHARE, "ALLOW");
        decide(allowedTwo, 1, Purpose.INTERNAL_SHARE, "ALLOW");
        score(allowedOne, ORGANIZER, 1);
        score(allowedOne, PARTICIPANT, 0);
        score(allowedTwo, ORGANIZER, 0);
        score(allowedTwo, PARTICIPANT, 1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 8; round++) {
                CyclicBarrier start = new CyclicBarrier(2);
                Callable<Integer> first = () -> {
                    start.await();
                    return recommend(eventId, ORGANIZER, 1, Purpose.INTERNAL_SHARE)
                            .andReturn().getResponse().getStatus();
                };
                Callable<Integer> second = () -> {
                    start.await();
                    return recommend(eventId, ORGANIZER, 2, Purpose.INTERNAL_SHARE)
                            .andReturn().getResponse().getStatus();
                };
                Future<Integer> statusOne = pool.submit(first);
                Future<Integer> statusTwo = pool.submit(second);

                assertThat(statusOne.get()).isEqualTo(200);
                assertThat(statusTwo.get()).isEqualTo(200);

                JsonNode read = body(readSelection(eventId, PARTICIPANT, Purpose.INTERNAL_SHARE)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.stale").value(false))
                        .andExpect(jsonPath("$.complete").value(true))
                        .andExpect(jsonPath("$.reasons.length()").value(0)));

                int requested = read.path("requestedCount").asInt();
                assertThat(requested).isIn(1, 2);
                assertThat(read.path("selectedPhotoVersionIds")).hasSize(requested);
                if (requested == 2) {
                    assertThat(read.path("metrics").path("minimumMemberUtility").asDouble()).isEqualTo(1.0);
                    assertThat(read.path("metrics").path("totalMemberUtility").asDouble()).isEqualTo(2.0);
                } else {
                    assertThat(read.path("metrics").path("minimumMemberUtility").asDouble()).isEqualTo(0.0);
                    assertThat(read.path("metrics").path("totalMemberUtility").asDouble()).isEqualTo(1.0);
                }

                Integer headCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM recommendation_results WHERE event_id = ? AND purpose = 'INTERNAL_SHARE'",
                        Integer.class, eventId);
                Integer versionCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM recommendation_selected_versions WHERE event_id = ? AND purpose = 'INTERNAL_SHARE'",
                        Integer.class, eventId);
                assertThat(headCount).isEqualTo(1);
                assertThat(versionCount).isEqualTo(requested);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void flywayUpgradeFromV9ThroughV10ToV11PreservesExistingDataAndEnforcesV11Constraints()
            throws Exception {
        String jdbcUrl = "jdbc:h2:mem:v9_to_v11_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        // 1. 直接运行应用自带的迁移至 V9，并写入既有活动、成员、照片与版本记录。
        Flyway.configure().dataSource(jdbcUrl, "sa", "").target("9").load().migrate();
        String existingEventId = UUID.randomUUID().toString();
        String existingPhotoId = UUID.randomUUID().toString();
        String existingVersionId = UUID.randomUUID().toString();
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "")) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO events (id, name, desired_photo_count) VALUES (?, ?, ?)")) {
                ps.setString(1, existingEventId);
                ps.setString(2, "Legacy V9 event");
                ps.setInt(3, 3);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO event_members (event_id, user_id, role) VALUES (?, ?, ?)")) {
                ps.setString(1, existingEventId);
                ps.setString(2, "organizer");
                ps.setString(3, "ORGANIZER");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO photos (id, event_id, uploader_id) VALUES (?, ?, ?)")) {
                ps.setString(1, existingPhotoId);
                ps.setString(2, existingEventId);
                ps.setString(3, "organizer");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO photo_versions (id, photo_id, event_id, version_number, media_type) VALUES (?, ?, ?, 1, 'image/png')")) {
                ps.setString(1, existingVersionId);
                ps.setString(2, existingPhotoId);
                ps.setString(3, existingEventId);
                ps.executeUpdate();
            }
        }

        // 2. 从 V9 升级经过 V10 到 V11，并校验迁移历史。
        Flyway upgraded = Flyway.configure().dataSource(jdbcUrl, "sa", "").target("11").load();
        var result = upgraded.migrate();
        assertThat(result.migrationsExecuted).isEqualTo(2);
        assertThat(result.targetSchemaVersion).isEqualTo("11");
        upgraded.validate();

        // 3. 核对旧活动与照片可读，并验证 V11 的主键、用途检查、外键与级联删除约束。
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement()) {
            try (var rs = st.executeQuery("SELECT name, desired_photo_count FROM events WHERE id = '" + existingEventId + "'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("name")).isEqualTo("Legacy V9 event");
                assertThat(rs.getInt("desired_photo_count")).isEqualTo(3);
            }
            try (var rs = st.executeQuery("SELECT id FROM photo_versions WHERE id = '" + existingVersionId + "'")) {
                assertThat(rs.next()).isTrue();
            }

            String head = """
                    INSERT INTO recommendation_results
                        (event_id, purpose, requested_count, complete, eligible_photo_count,
                         minimum_member_utility, total_member_utility, eligibility_fingerprint)
                    VALUES ('%s', '%s', 2, TRUE, 2, 1.0, 2.0, '%s')
                    """;
            String version = """
                    INSERT INTO recommendation_selected_versions (event_id, purpose, sort_order, photo_version_id)
                    VALUES ('%s', '%s', 0, '%s')
                    """;
            String reason = """
                    INSERT INTO recommendation_reasons (event_id, purpose, reason_code, photo_count)
                    VALUES ('%s', '%s', 'AUTHORIZATION_REQUIRED', 1)
                    """;
            String fingerprint = "a".repeat(64);
            for (String insert : List.of(head.formatted(existingEventId, "INTERNAL_SHARE", fingerprint),
                    version.formatted(existingEventId, "INTERNAL_SHARE", existingVersionId),
                    reason.formatted(existingEventId, "INTERNAL_SHARE"))) {
                assertThat(st.executeUpdate(insert)).isEqualTo(1);
                // H2 23505：主表及两个子表均拒绝重复主键。
                assertSqlState(st, insert, "23505");
            }

            // 非法用途、缺少活动父行，以及活动相同但用途不同的两个孤立子行。
            assertSqlState(st, head.formatted(existingEventId, "INVALID", fingerprint), "23513");
            assertSqlState(st, head.formatted("missing-event", "PUBLIC_POST", fingerprint), "23506");
            assertSqlState(st, version.formatted(existingEventId, "PUBLIC_POST", existingVersionId), "23506");
            assertSqlState(st, reason.formatted(existingEventId, "PUBLIC_POST"), "23506");

            // 删除主表记录时，子表版本与原因记录级联清除。
            st.executeUpdate("DELETE FROM recommendation_results WHERE event_id = '" + existingEventId + "'");
            try (var rs = st.executeQuery("SELECT COUNT(*) FROM recommendation_selected_versions")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
            try (var rs = st.executeQuery("SELECT COUNT(*) FROM recommendation_reasons")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    private void assertSqlState(Statement st, String insert, String expectedState) {
        assertThatThrownBy(() -> st.executeUpdate(insert)).isInstanceOfSatisfying(SQLException.class,
                error -> assertThat(error.getSQLState()).isEqualTo(expectedState));
    }

    private String createEventWithParticipant(String name, int desiredCount) throws Exception {
        String eventId = createEvent(name, desiredCount);
        addParticipant(eventId);
        return eventId;
    }

    private String createEvent(String name, int desiredCount) throws Exception {
        return body(mvc.perform(post("/api/events")
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"desiredPhotoCount\":" + desiredCount + "}"))
                .andExpect(status().isCreated())).path("id").asText();
    }

    private void addParticipant(String eventId) throws Exception {
        mvc.perform(post("/api/events/{event}/members", eventId)
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"participant\"}"))
                .andExpect(status().isNoContent());
    }

    private Photo upload(String eventId) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        JsonNode photo = body(mvc.perform(multipart("/api/events/{event}/photos", eventId)
                        .file(new MockMultipartFile("file", "synthetic.png", "image/png", output.toByteArray()))
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isCreated()));
        return new Photo(eventId, photo.path("photoId").asText(), photo.path("photoVersionId").asText());
    }

    private void confirmRoster(Photo photo, long revision, String... userIds) throws Exception {
        var request = json.createObjectNode().put("subjectRevision", revision);
        var users = request.putArray("userIds");
        for (String userId : userIds) {
            users.add(userId);
        }
        mvc.perform(put("/api/events/{event}/photos/{photo}/versions/{version}/subjects",
                        photo.eventId(), photo.photoId(), photo.versionId())
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.toString()))
                .andExpect(status().isOk());
    }

    private void decide(Photo photo, long revision, Purpose purpose, String decision) throws Exception {
        var request = json.createObjectNode()
                .put("photoVersionId", photo.versionId())
                .put("subjectRevision", revision)
                .put("purpose", purpose.name())
                .put("decision", decision);
        mvc.perform(put("/api/events/{event}/photos/{photo}/consents/me", photo.eventId(), photo.photoId())
                        .header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.toString()))
                .andExpect(status().isNoContent());
    }

    private void score(Photo photo, String token, int value) throws Exception {
        var request = json.createObjectNode().put("photoVersionId", photo.versionId()).put("value", value);
        mvc.perform(put("/api/events/{event}/photos/{photo}/preferences/me", photo.eventId(), photo.photoId())
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.toString()))
                .andExpect(status().isNoContent());
    }

    private JsonNode confirmSelection(String eventId, Purpose purpose, Photo... photos) throws Exception {
        var request = json.createObjectNode().put("purpose", purpose.name());
        var items = request.putArray("items");
        for (Photo photo : photos) {
            items.addObject()
                    .put("photoId", photo.photoId())
                    .put("photoVersionId", photo.versionId())
                    .put("subjectRevision", 1);
        }
        return body(mvc.perform(post("/api/events/{event}/confirmed-selections", eventId)
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request.toString()))
                .andExpect(status().isCreated()));
    }

    private ResultActions recommend(String eventId, String token, int count, Purpose purpose) throws Exception {
        var request = json.createObjectNode().put("count", count).put("purpose", purpose.name());
        return mvc.perform(post("/api/events/{event}/selections", eventId)
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(request.toString()));
    }

    private ResultActions readSelection(String eventId, String token, Purpose purpose) throws Exception {
        return mvc.perform(get("/api/events/{event}/selections", eventId)
                .param("purpose", purpose.name())
                .header(HttpHeaders.AUTHORIZATION, token));
    }

    private JsonNode findById(JsonNode array, String id) {
        for (JsonNode item : array) {
            if (id.equals(item.path("id").asText())) {
                return item;
            }
        }
        throw new AssertionError("Event not found: " + id);
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private record Photo(String eventId, String photoId, String versionId) {}
}
