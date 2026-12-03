package com.groupphoto.consensus.photo;

import static com.groupphoto.consensus.support.SyntheticActors.ORGANIZER;
import static com.groupphoto.consensus.support.SyntheticActors.ORGANIZER_ID;
import static com.groupphoto.consensus.support.SyntheticActors.ORGANIZER_PROPERTY;
import static com.groupphoto.consensus.support.SyntheticActors.PARTICIPANT;
import static com.groupphoto.consensus.support.SyntheticActors.PARTICIPANT_ID;
import static com.groupphoto.consensus.support.SyntheticActors.PARTICIPANT_PROPERTY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.groupphoto.consensus.authorization.ConsentService;
import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.recommendation.FairSelector;
import com.groupphoto.consensus.recommendation.SelectionInput;
import com.groupphoto.consensus.recommendation.SelectionResult;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {ORGANIZER_PROPERTY, PARTICIPANT_PROPERTY})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReviewedPhotoExportIntegrationTest {
    private static final String INTERNAL = "INTERNAL_SHARE";
    private static final String PUBLIC = "PUBLIC_POST";

    @TempDir
    static Path root;

    @DynamicPropertySource
    static void temporaryStorage(DynamicPropertyRegistry registry) {
        registry.add("app.photo.root", () -> root.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ConsentService consents;
    @MockitoSpyBean LocalPhotoStorage storage;

    @Test
    void deliversOnlyExactReviewedFilesThenRejectsTheWholeZipAfterRevocation() throws Exception {
        String event = event();
        Photo first = upload(event, "png", 12);
        Photo second = upload(event, "jpeg", 21);
        upload(event, "png", 40); // This photo is outside the confirmed list.
        for (Photo photo : List.of(first, second)) {
            roster(photo, 0, "participant");
            decide(photo, INTERNAL, "ALLOW");
            decide(photo, PUBLIC, "ALLOW");
        }
        String download = confirm(event, first, second);

        var entries = exportOriginals(download);
        assertThat(entries.keySet()).containsExactly(first.versionId() + ".png", second.versionId() + ".jpg");
        assertThat(entries.get(first.versionId() + ".png")).isEqualTo(first.bytes());
        assertThat(entries.get(second.versionId() + ".jpg")).isEqualTo(second.bytes());

        decide(second, INTERNAL, "DENY");
        assertInvalidated(mvc.perform(get(download).param("purpose", PUBLIC).header(HttpHeaders.AUTHORIZATION, ORGANIZER)));
    }

    @Test
    void revocationRemovesTheCandidateAndRequiresANewConfirmedSelectionBeforeDelivery() throws Exception {
        String event = event();
        Photo retained = upload(event, "png", 12);
        Photo revoked = upload(event, "png", 20);
        for (Photo photo : List.of(retained, revoked)) {
            roster(photo, 0, "participant");
            decide(photo, INTERNAL, "ALLOW");
        }
        decide(revoked, PUBLIC, "ALLOW");
        String oldDownload = confirm(event, retained, revoked);
        assertThat(selectForInternalSharing(event, retained, revoked).selectedPhotoVersionIds())
                .containsExactly(revoked.versionId(), retained.versionId());

        decide(revoked, INTERNAL, "DENY");
        readConsent(revoked, INTERNAL).andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("DENY"));
        readConsent(revoked, PUBLIC).andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("ALLOW"));
        var recomputed = selectForInternalSharing(event, retained, revoked);
        assertThat(recomputed.selectedPhotoVersionIds()).containsExactly(retained.versionId());
        assertThat(recomputed.complete()).isFalse();
        assertThat(recomputed.metrics().eligiblePhotoCount()).isEqualTo(1);
        assertThat(recomputed.reasons()).contains(
                new SelectionResult.ReasonCount(SelectionResult.ReasonCode.AUTHORIZATION_REQUIRED, 1),
                new SelectionResult.ReasonCount(SelectionResult.ReasonCode.INSUFFICIENT_CANDIDATES, 1));

        assertInvalidatedBeforePreparing(oldDownload);
        submitConfirmation(event, retained, revoked).andExpect(status().isConflict());
        String newDownload = confirm(event, retained);
        assertThat(newDownload).isNotEqualTo(oldDownload);
        var entries = exportOriginals(newDownload);
        String retainedName = retained.versionId() + ".png";
        assertThat(entries.keySet()).containsExactly(retainedName);
        assertThat(entries.get(retainedName)).isEqualTo(retained.bytes());
        assertInvalidatedBeforePreparing(oldDownload);
    }

    @Test
    void preservesConfirmedVersionsAcrossRealUploadsAndFiltersTheMemberView() throws Exception {
        String event = event();
        String selections = "/api/events/" + event + "/confirmed-selections";
        Photo first = upload(event, "png", 12);
        Photo second = upload(event, "png", 20);
        roster(first, 0, "participant");
        decide(first, INTERNAL, "ALLOW");
        roster(second, 0);
        String download = confirm(event, second, first);
        var confirmed = json.readTree(mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].purpose").value(INTERNAL))
                .andExpect(jsonPath("$[0].items[0].photoVersionId").value(second.versionId()))
                .andExpect(jsonPath("$[0].items[1].photoVersionId").value(first.versionId()))
                .andReturn().getResponse().getContentAsString()).get(0);
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].items.length()").value(2));

        Photo edited = uploadVersion(first);
        roster(edited, 0, "participant");
        decide(edited, INTERNAL, "ALLOW");
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()).andExpect(content().json("[" + confirmed + "]", JsonCompareMode.STRICT));
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].items.length()").value(1))
                .andExpect(jsonPath("$[0].items[0].photoVersionId").value(second.versionId()));
        assertInvalidated(mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, ORGANIZER)));

        String next = confirm(event, second, edited);
        assertThat(next).isNotEqualTo(download);
        mvc.perform(get(next).header(HttpHeaders.AUTHORIZATION, ORGANIZER)).andExpect(status().isOk());
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[*].items[*].photoVersionId", hasItem(edited.versionId())));
    }

    @Test
    void limitsVerificationToTheEventAndCurrentlyPermittedPurposeAndRoster() throws Exception {
        String event = event();
        String selections = "/api/events/" + event + "/confirmed-selections";
        Photo photo = upload(event, "png", 12);
        roster(photo, 0, "participant");
        decide(photo, INTERNAL, "ALLOW");
        decide(photo, PUBLIC, "ALLOW");
        submitConfirmation(event, PARTICIPANT, photo).andExpect(status().isForbidden());
        confirm(event, photo);
        decide(photo, INTERNAL, "DENY");
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        decide(photo, INTERNAL, "ALLOW");
        roster(photo, 1);
        mvc.perform(get(selections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get(selections)).andExpect(status().isUnauthorized());
        String otherSelections = "/api/events/" + organizerOnlyEvent() + "/confirmed-selections";
        mvc.perform(get(otherSelections).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get(otherSelections).header(HttpHeaders.AUTHORIZATION, PARTICIPANT)).andExpect(status().isForbidden());
    }

    @Test
    void rechecksAllVersionsAfterPreparingTheZip() throws Exception {
        String event = event();
        Photo first = upload(event, "png", 12);
        Photo second = upload(event, "png", 20);
        for (Photo photo : List.of(first, second)) {
            roster(photo, 0, "participant");
            decide(photo, INTERNAL, "ALLOW");
        }
        String download = confirm(event, first, second);
        doAnswer(call -> {
            decide(first, INTERNAL, "DENY");
            return call.callRealMethod();
        }).when(storage).openOriginal(UUID.fromString(second.versionId()));

        assertInvalidated(mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, ORGANIZER)));
    }

    @Test
    void isolatesEventsAndRejectsAChangedRosterOrVersion() throws Exception {
        String event = event();
        Photo first = upload(event, "png", 12);
        Photo second = upload(event, "png", 20);
        roster(first, 0);
        roster(second, 0);
        String download = confirm(event, first, second);
        mvc.perform(get(download)).andExpect(status().isUnauthorized());
        mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, PARTICIPANT))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
        String otherEvent = event();
        mvc.perform(get(download.replace(event, otherEvent)).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));

        Photo updated = uploadVersion(second);
        assertInvalidatedBeforePreparing(download);

        roster(updated, 0);
        String rosterChanged = confirm(event, first, updated);
        roster(first, 1, "participant");
        readConsent(first, INTERNAL).andExpect(status().isOk())
                .andExpect(jsonPath("$.subjectRevision").value(2))
                .andExpect(jsonPath("$.decision").value("PENDING"));
        assertInvalidatedBeforePreparing(rosterChanged);
        mvc.perform(put(first.resource() + "/consents/me").header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                        .contentType(MediaType.APPLICATION_JSON).content(json.createObjectNode()
                                .put("photoVersionId", first.versionId()).put("subjectRevision", 2)
                                .put("purpose", INTERNAL).put("decision", "ALLOW").toString()))
                .andExpect(status().isNoContent());
        assertInvalidatedBeforePreparing(rosterChanged);
    }

    @Test
    void rejectsUnconfirmedOrDuplicateItemsAndDoesNotPublishPartialArchives() throws Exception {
        String event = event();
        Photo first = upload(event, "png", 12);
        Photo second = upload(event, "png", 20);
        roster(first, 0);
        submitConfirmation(event, first, second).andExpect(status().isConflict());
        submitConfirmation(event, first, first).andExpect(status().isBadRequest());
        roster(second, 0, "participant");
        submitConfirmation(event, first, second).andExpect(status().isConflict()); // Pending.
        decide(second, INTERNAL, "ALLOW");
        String download = confirm(event, first, second);
        Files.delete(root.resolve(second.versionId()).resolve("original"));
        mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION));
    }

    private void assertInvalidated(ResultActions result) throws Exception {
        result.andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.detail").value("The confirmed selection is no longer valid; review it again"));
    }

    private void assertInvalidatedBeforePreparing(String download) throws Exception {
        clearInvocations(storage);
        assertInvalidated(mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, ORGANIZER)));
        verify(storage, never()).openOriginal(any(UUID.class));
    }

    private LinkedHashMap<String, byte[]> exportOriginals(String download) throws Exception {
        byte[] zip = mvc.perform(get(download).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().exists(HttpHeaders.CONTENT_DISPOSITION))
                .andReturn().getResponse().getContentAsByteArray();
        var entries = new LinkedHashMap<String, byte[]>();
        try (var stream = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                assertThat(entries.put(entry.getName(), stream.readAllBytes())).isNull();
            }
        }
        return entries;
    }

    private SelectionResult selectForInternalSharing(String event, Photo retained, Photo revoked) {
        var members = List.of(new SelectionInput.EventMember(ORGANIZER_ID), new SelectionInput.EventMember(PARTICIPANT_ID));
        var candidates = List.of(retained, revoked).stream().map(photo -> new SelectionInput.Candidate(
                photo.photoId(), photo.versionId(), 1, consents.evaluateForRecommendation(
                        event, photo.photoId(), photo.versionId(), ORGANIZER_ID, Purpose.INTERNAL_SHARE))).toList();
        var preferences = List.of(
                new SelectionInput.Preference(ORGANIZER_ID, retained.versionId(), 0),
                new SelectionInput.Preference(ORGANIZER_ID, revoked.versionId(), 1),
                new SelectionInput.Preference(PARTICIPANT_ID, retained.versionId(), 0),
                new SelectionInput.Preference(PARTICIPANT_ID, revoked.versionId(), 1));
        return FairSelector.select(new SelectionInput(event, Purpose.INTERNAL_SHARE, 2, members, candidates, preferences));
    }

    private String organizerOnlyEvent() throws Exception {
        String body = mvc.perform(post("/api/events").header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Reviewed export\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).required("id").asText();
    }

    private String event() throws Exception {
        String event = organizerOnlyEvent();
        mvc.perform(post("/api/events/{id}/members", event).header(HttpHeaders.AUTHORIZATION, ORGANIZER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"participant\"}"))
                .andExpect(status().isNoContent());
        return event;
    }

    private Photo upload(String event, String format, int width) throws Exception {
        byte[] bytes = SyntheticImages.image(format, width, 12);
        String path = "/api/events/" + event + "/photos";
        var file = new MockMultipartFile("file", "synthetic." + format, "image/" + format, bytes);
        String body = mvc.perform(multipart(path).file(file).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var payload = json.readTree(body);
        String photo = payload.required("photoId").asText();
        return new Photo(path + "/" + photo, photo, payload.required("photoVersionId").asText(), bytes);
    }

    private Photo uploadVersion(Photo base) throws Exception {
        byte[] bytes = SyntheticImages.image("png", 30, 12);
        var file = new MockMultipartFile("file", "edit.png", "image/png", bytes);
        String response = mvc.perform(multipart(base.resource() + "/versions").file(file)
                        .param("baseVersionId", base.versionId()).header(HttpHeaders.AUTHORIZATION, ORGANIZER))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String version = json.readTree(response).required("photo").required("photoVersionId").asText();
        return new Photo(base.resource(), base.photoId(), version, bytes);
    }

    private void roster(Photo photo, long revision, String... users) throws Exception {
        var body = json.createObjectNode().put("subjectRevision", revision);
        var roster = body.putArray("userIds");
        for (String user : users) roster.add(user);
        mvc.perform(put(photo.resource() + "/versions/" + photo.versionId() + "/subjects")
                        .header(HttpHeaders.AUTHORIZATION, ORGANIZER).contentType(MediaType.APPLICATION_JSON)
                        .content(body.toString()))
                .andExpect(status().isOk());
    }

    private void decide(Photo photo, String purpose, String decision) throws Exception {
        var body = json.createObjectNode().put("photoVersionId", photo.versionId()).put("subjectRevision", 1)
                .put("purpose", purpose).put("decision", decision);
        mvc.perform(put(photo.resource() + "/consents/me").header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isNoContent());
    }

    private ResultActions readConsent(Photo photo, String purpose) throws Exception {
        return mvc.perform(get(photo.resource() + "/consents/me").header(HttpHeaders.AUTHORIZATION, PARTICIPANT)
                .param("photoVersionId", photo.versionId()).param("purpose", purpose));
    }

    private ResultActions submitConfirmation(String event, Photo... photos) throws Exception {
        return submitConfirmation(event, ORGANIZER, photos);
    }

    private ResultActions submitConfirmation(String event, String actor, Photo... photos) throws Exception {
        var body = json.createObjectNode().put("purpose", INTERNAL);
        var items = body.putArray("items");
        for (Photo photo : photos) {
            items.addObject().put("photoId", photo.photoId()).put("photoVersionId", photo.versionId()).put("subjectRevision", 1);
        }
        return mvc.perform(post("/api/events/" + event + "/confirmed-selections").header(HttpHeaders.AUTHORIZATION, actor)
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }

    private String confirm(String event, Photo... photos) throws Exception {
        var body = submitConfirmation(event, photos).andExpect(status().isCreated())
                .andExpect(jsonPath("$.purpose").value(INTERNAL))
                .andReturn().getResponse().getContentAsString();
        return "/api/events/" + event + "/confirmed-selections/" + json.readTree(body).required("selectionId").asText() + "/export";
    }

    private record Photo(String resource, String photoId, String versionId, byte[] bytes) {}
}
