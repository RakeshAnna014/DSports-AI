package com.dsports.cricket.application.port;

import com.dsports.cricket.domain.model.MatchStatus;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/** Read-only queries behind the assistant's cricket facts: who has a public profile, which matches a team finished, and how a team's players did in them. */
public interface PlayInsightsPort {

    record PlayerRef(UUID id, String name) {
    }

    record FinishedMatch(UUID matchId, UUID teamA, UUID teamB, MatchStatus status, Instant at) {
    }

    record Leader(UUID playerId, String name, int runs, int wickets) {
    }

    /** Players with a public statistics page (linked to an account and not hidden) whose name contains the text, any letter case. */
    Flux<PlayerRef> publicPlayers(String namePart, int limit);

    /** Matches the team played that are over (completed, abandoned or no result), newest first. */
    Flux<FinishedMatch> finishedOfTeam(UUID teamId, int limit);

    /** Over matches of any of these teams, newest first. */
    Flux<FinishedMatch> finishedOfTeams(java.util.Collection<UUID> teamIds, int limit);

    /** Matches between these two teams that are over, newest first. */
    Flux<FinishedMatch> finishedBetween(UUID teamA, UUID teamB, int limit);

    /** Runs and wickets of the team's own players in these matches (a player is counted for the side they were picked for). */
    Flux<Leader> teamLeaders(UUID teamId, Collection<UUID> matchIds);
}
