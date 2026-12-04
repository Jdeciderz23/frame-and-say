package com.groupphoto.consensus.membership;

import com.groupphoto.consensus.identity.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InvitationController {
    private static final String EVENT_INVITATIONS = "/api/events/{eventId}/invitations";
    private final CurrentActor actor;
    private final EventInvitations invitations;

    InvitationController(CurrentActor actor, EventInvitations invitations) {
        this.actor = actor;
        this.invitations = invitations;
    }

    @PostMapping(EVENT_INVITATIONS)
    @ResponseStatus(HttpStatus.CREATED)
    EventInvitations.CreatedInvitation create(@PathVariable String eventId) {
        return invitations.create(eventId, actor.requireId());
    }

    @GetMapping(EVENT_INVITATIONS)
    List<EventInvitations.InvitationView> list(@PathVariable String eventId) {
        return invitations.list(eventId, actor.requireId());
    }

    @DeleteMapping(EVENT_INVITATIONS + "/{invitationId}")
    EventInvitations.InvitationView revoke(@PathVariable String eventId, @PathVariable String invitationId) {
        return invitations.revoke(eventId, invitationId, actor.requireId());
    }

    @PostMapping("/api/invitations/accept")
    EventInvitations.AcceptedInvitation accept(@Valid @RequestBody AcceptInvitation request) {
        return invitations.accept(request.token(), actor.requireId());
    }

    record AcceptInvitation(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {
        @Override
        public String toString() {
            return "AcceptInvitation";
        }
    }
}
