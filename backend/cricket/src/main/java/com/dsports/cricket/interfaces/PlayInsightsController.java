package com.dsports.cricket.interfaces;

import com.dsports.cricket.application.usecase.PlayInsightsUseCase;
import com.dsports.cricket.application.usecase.PlayInsightsUseCase.HeadToHead;
import com.dsports.cricket.application.usecase.PlayInsightsUseCase.PlayerRef;
import com.dsports.cricket.application.usecase.PlayInsightsUseCase.TeamInsights;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Cricket facts for the assistant (and anyone): a public search of players with a public statistics page, and the record of a team and two teams against each other for people who can see them. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Cricket insights")
public class PlayInsightsController {

    private final PlayInsightsUseCase insights;

    public PlayInsightsController(PlayInsightsUseCase insights) {
        this.insights = insights;
    }

    @GetMapping("/public/players")
    @Operation(summary = "Find players with a public statistics page (no sign-in)", description = "By part of a name (3 to 40 letters), at most 10 results: only the player's id and name. A player appears only when they are linked to an account and have not hidden their profile.")
    public Flux<PlayerRef> publicPlayers(@RequestParam String name) {
        return insights.publicPlayers(name);
    }

    @GetMapping("/teams/{teamId}/insights")
    @Operation(summary = "A team's record", description = "Played, won, lost, tied and no result over its finished matches, its latest five results, its top run scorer and wicket taker. Only for people who can see the team; anyone else gets 404.")
    public Mono<TeamInsights> teamInsights(Authentication authentication, @PathVariable UUID teamId) {
        return insights.teamInsights(Principals.actor(authentication), teamId);
    }

    @GetMapping("/teams/{teamId}/head-to-head/{otherTeamId}")
    @Operation(summary = "Two teams against each other", description = "Finished matches between the two teams and who won each. You must be able to see at least one of the two teams; otherwise 404.")
    public Mono<HeadToHead> headToHead(Authentication authentication, @PathVariable UUID teamId, @PathVariable UUID otherTeamId) {
        return insights.headToHead(Principals.actor(authentication), teamId, otherTeamId);
    }
}
