package com.dsports.cricket.application.port;

import com.dsports.cricket.domain.tournament.Leaderboards;
import com.dsports.cricket.domain.tournament.Tournament;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

/** Where tournaments, their teams and their fixtures are kept. Nothing here deletes a fixture: once it exists (and may have a scoring log) it stays. */
public interface TournamentRepository {

    record Entry(UUID teamId, int seed) {
    }

    /** One pairing of a round and the ordinary match played for it ({@code matchId} and {@code teamB} are null for a knockout bye). */
    record Fixture(UUID id, UUID tournamentId, int round, int position, UUID teamA, UUID teamB, UUID matchId, UUID decidedWinner, String decidedReason, Instant decidedAt) {
        public boolean isBye() {
            return teamB == null;
        }
    }

    Mono<Tournament> findById(UUID id);

    /** Tournaments anyone may see (drafts included, so an organiser can share the link early), newest first; {@code city} is matched without regard to case; null means every city. */
    Flux<Tournament> findPublic(String city, Tournament.Status status, int limit, int offset);

    Flux<Tournament> findByOrganiser(UUID organiser);

    /** Stores a new tournament (version 0). */
    Mono<Tournament> create(Tournament tournament);

    /** Updates name, city, dates and status with the version the caller read; a stale version is {@code OPTIMISTIC_LOCKING_CONFLICT}. Returns the tournament with its new version. */
    Mono<Tournament> update(Tournament tournament);

    /** Teams in seed order. */
    Flux<Entry> teams(UUID tournamentId);

    /** A team already in this tournament is {@code ALREADY_A_MEMBER}. */
    Mono<Void> addTeam(UUID tournamentId, UUID teamId, int seed);

    /** Removes the team and closes the gap in the seeds, so seeds stay 1..n. */
    Mono<Void> removeTeam(UUID tournamentId, UUID teamId);

    Flux<Fixture> fixtures(UUID tournamentId);

    Mono<Fixture> findFixture(UUID fixtureId);

    Mono<Void> addFixture(Fixture fixture);

    Mono<Void> decide(UUID fixtureId, UUID winnerTeamId, String reason, UUID decidedBy, Instant at);

    /** Each player's figures in each finished match of the tournament (the stats projection of the ball log). */
    Flux<Leaderboards.Stat> statRows(UUID tournamentId);

    /** Whether a tournament fixture owns this match (to tell a tournament match from an ordinary one). */
    Mono<UUID> tournamentOfMatch(UUID matchId);
}
