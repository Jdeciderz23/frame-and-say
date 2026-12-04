package com.groupphoto.consensus.identity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/accounts/{userId}/suspension")
class AccountModerationController {
    private final CurrentActor actor;
    private final AccountModeration moderation;

    AccountModerationController(CurrentActor actor, AccountModeration moderation) {
        this.actor = actor;
        this.moderation = moderation;
    }

    @PutMapping
    AccountModeration.Suspension suspend(@PathVariable String userId) {
        return moderation.suspend(actor.requireId(), userId);
    }

    @GetMapping
    AccountModeration.Suspension read(@PathVariable String userId) {
        return moderation.read(actor.requireId(), userId);
    }
}
