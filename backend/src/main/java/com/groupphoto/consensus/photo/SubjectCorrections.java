package com.groupphoto.consensus.photo;

import com.groupphoto.consensus.membership.EventMembership;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class SubjectCorrections {
    private final JdbcTemplate jdbc;
    private final EventMembership membership;
    private final PhotoCatalog catalog;

    SubjectCorrections(JdbcTemplate jdbc, EventMembership membership, PhotoCatalog catalog) {
        this.jdbc = jdbc;
        this.membership = membership;
        this.catalog = catalog;
    }

    public Review list(String eventId, String photoId, String versionId, String actorId) {
        membership.requireOrganizer(eventId, actorId);
        var version = catalog.requireCurrentVersion(eventId, photoId, versionId);
        var corrections = jdbc.query("""
                SELECT reporter_id, user_id, include_subject FROM photo_subject_corrections
                WHERE photo_version_id = ? AND subject_revision = ?
                ORDER BY reporter_id, user_id
                """, (row, index) -> new Correction(row.getString("reporter_id"), row.getString("user_id"),
                row.getBoolean("include_subject")), versionId, version.subjectRevision());
        return new Review(version.subjectRevision(), corrections);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void report(String eventId, String photoId, String versionId, String actorId, String userId,
                       long subjectRevision, boolean includeSubject) {
        membership.requireMember(eventId, actorId);
        var version = catalog.lockCurrentVersion(eventId, photoId, versionId);
        if (version.subjectRevision() != subjectRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The subject roster changed; refresh before reporting");
        }
        if (!membership.isMember(eventId, userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The reported person must belong to this event");
        }
        jdbc.update("""
                INSERT INTO photo_subject_corrections
                    (photo_version_id, event_id, subject_revision, reporter_id, user_id, include_subject)
                VALUES (?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE include_subject = ?
                """, versionId, eventId, subjectRevision, actorId, userId, includeSubject, includeSubject);
    }

    record Review(long subjectRevision, List<Correction> corrections) {}

    record Correction(String reporterId, String userId, boolean includeSubject) {}
}
