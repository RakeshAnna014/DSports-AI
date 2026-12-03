package com.dsports.cricket.infrastructure.persistence;

import com.dsports.cricket.application.port.PlayInsightsPort;
import com.dsports.cricket.domain.model.MatchStatus;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

public class PlayInsightsR2dbcAdapter implements PlayInsightsPort {

    private static final String OVER = "status IN ('COMPLETED', 'ABANDONED', 'NO_RESULT')";

    private final DatabaseClient db;

    public PlayInsightsR2dbcAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Flux<PlayerRef> publicPlayers(String namePart, int limit) {
        // The default escape character of LIKE is the backslash, so the escaped text is matched literally.
        var like = "%" + namePart.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return db.sql("SELECT id, name FROM players WHERE customer_id IS NOT NULL AND public_profile AND name ILIKE :like ORDER BY lower(name), id LIMIT :limit")
            .bind("like", like).bind("limit", Math.max(1, Math.min(limit, 20))).map((r, m) -> new PlayerRef(r.get("id", UUID.class), r.get("name", String.class))).all();
    }

    @Override
    public Flux<FinishedMatch> finishedOfTeam(UUID teamId, int limit) {
        return db.sql("SELECT id, team_a_id, team_b_id, status, updated_at FROM matches WHERE (team_a_id = :t OR team_b_id = :t) AND " + OVER + " ORDER BY updated_at DESC, id LIMIT :l")
            .bind("t", teamId).bind("l", Math.max(1, Math.min(limit, 100))).map((r, m) -> match(r)).all();
    }

    @Override
    public Flux<FinishedMatch> finishedOfTeams(java.util.Collection<UUID> teamIds, int limit) {
        if (teamIds.isEmpty()) {
            return Flux.empty();
        }
        return db.sql("SELECT id, team_a_id, team_b_id, status, updated_at FROM matches WHERE (team_a_id = ANY(:ids) OR team_b_id = ANY(:ids)) AND " + OVER + " ORDER BY updated_at DESC, id LIMIT :l")
            .bind("ids", teamIds.toArray(UUID[]::new)).bind("l", Math.max(1, Math.min(limit, 100))).map((r, m) -> match(r)).all();
    }

    @Override
    public Flux<FinishedMatch> finishedBetween(UUID teamA, UUID teamB, int limit) {
        return db.sql("SELECT id, team_a_id, team_b_id, status, updated_at FROM matches WHERE ((team_a_id = :a AND team_b_id = :b) OR (team_a_id = :b AND team_b_id = :a)) AND " + OVER
                + " ORDER BY updated_at DESC, id LIMIT :l")
            .bind("a", teamA).bind("b", teamB).bind("l", Math.max(1, Math.min(limit, 100))).map((r, m) -> match(r)).all();
    }

    @Override
    public Flux<Leader> teamLeaders(UUID teamId, Collection<UUID> matchIds) {
        if (matchIds.isEmpty()) {
            return Flux.empty();
        }
        return db.sql("""
                SELECT s.player_id, p.name, sum(s.runs) AS runs, sum(s.wickets) AS wickets
                  FROM player_match_stats s
                  JOIN match_players mp ON mp.match_id = s.match_id AND mp.player_id = s.player_id AND mp.team_id = :t
                  JOIN players p ON p.id = s.player_id
                 WHERE s.match_id = ANY(:ids)
                 GROUP BY s.player_id, p.name""")
            .bind("t", teamId).bind("ids", matchIds.toArray(UUID[]::new))
            .map((r, m) -> new Leader(r.get("player_id", UUID.class), r.get("name", String.class), r.get("runs", Long.class).intValue(), r.get("wickets", Long.class).intValue())).all();
    }

    private static FinishedMatch match(io.r2dbc.spi.Row r) {
        return new FinishedMatch(r.get("id", UUID.class), r.get("team_a_id", UUID.class), r.get("team_b_id", UUID.class), MatchStatus.valueOf(r.get("status", String.class)), r.get("updated_at", Instant.class));
    }
}
