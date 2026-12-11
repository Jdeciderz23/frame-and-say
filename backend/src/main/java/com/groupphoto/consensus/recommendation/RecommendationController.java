package com.groupphoto.consensus.recommendation;

import com.groupphoto.consensus.authorization.Publications.Purpose;
import com.groupphoto.consensus.identity.CurrentActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/events/{eventId}/selections")
class RecommendationController {
    private final CurrentActor actor;
    private final RecommendationService recommendations;

    RecommendationController(CurrentActor actor, RecommendationService recommendations) {
        this.actor = actor;
        this.recommendations = recommendations;
    }

    @PostMapping
    SelectionResult select(@PathVariable String eventId, @Valid @RequestBody SelectPhotos request) {
        return recommendations.select(eventId, actor.requireId(), request.count(), request.purpose());
    }

    @GetMapping
    SelectionResult read(@PathVariable String eventId,
                         @RequestParam(defaultValue = "INTERNAL_SHARE") Purpose purpose) {
        return recommendations.read(eventId, actor.requireId(), purpose);
    }

    record SelectPhotos(@NotNull @Min(1) @Max(100) Integer count, @NotNull Purpose purpose) {}
}
