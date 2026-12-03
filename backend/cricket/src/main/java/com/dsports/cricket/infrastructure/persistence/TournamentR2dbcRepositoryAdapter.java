package com.dsports.cricket.infrastructure.persistence;

import com.dsports.cricket.application.port.TournamentRepository;
import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.BallType;
import com.dsports.cricket.domain.tournament.Leaderboards;
import com.dsports.cricket.domain.tournament.PointsTable;
import com.dsports.cricket.domain.tournament.Tournament;
import io.r2dbc.spi.Row;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Direct SQL over the tournament tables. Writes use the caller's transaction (the use case runs them together). */
public class TournamentR2dbcRepositoryAdapter implements TournamentRepository {

    private static final String COLUMNS = "id, name, organiser_id, city, starts_on, ends_on, format, overs, ball_type, balls_per_over, players_per_side, points_win, points_tie, points_no_result, status, version, created_at, updated_at";

    private final DatabaseClient db;

    public TournamentR2dbcRepositoryAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Tournament> findById(UUID id) {
        return db.sql("SELECT " + COLUMNS + " FROM tournaments WHERE id = :id").bind("id", id).map((r, m) -> map(r)).one();
    }

    @Override
    public Flux<Tournament> findPublic(String city, Tournament.Status status, int limit, int offset) {
        var where = new StringBuilder("WHERE TRUE");
        if (city != null && !city.isBlank()) {
            where.append(" AND lower(city) = lower(:city)");
        }
        if (status != null) {
            where.append(" AND status = :status");
        }
        var spec = db.sql("SELECT " + COLUMNS + " FROM tournaments " + where + " ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset").bind("limit", limit).bind("offset", offset);
        if (city != null && !city.isBlank()) {
            spec = spec.bind("city", city.strip());
        }
        if (status != null) {
            spec = spec.bind("status", status.name());
        }
        return spec.map((r, m) -> map(r)).all();
    }

    @Override
    public Flux<Tournament> findByOrganiser(UUID organiser) {
        return db.sql("SELECT " + COLUMNS + " FROM tournaments WHERE organiser_id = :o ORDER BY created_at DESC, id").bind("o", organiser).map((r, m) -> map(r)).all();
    }

    @Override
    public Mono<Tournament> create(Tournament t) {
        var spec = db.sql("INSERT INTO tournaments (" + COLUMNS + ") VALUES (:id, :name, :org, :city, :starts, :ends, :format, :overs, :ball, :bpo, :pps, :win, :tie, :nr, :status, :version, :created, :updated)")
            .bind("id", t.id()).bind("name", t.name()).bind("org", t.organiserId()).bind("format", t.format().name()).bind("overs", t.overs()).bind("ball", t.ballType().name())
            .bind("bpo", t.ballsPerOver()).bind("pps", t.playersPerSide()).bind("win", t.rules().win()).bind("tie", t.rules().tie()).bind("nr", t.rules().noResult())
            .bind("status", t.status().name()).bind("version", 0).bind("created", t.createdAt()).bind("updated", t.updatedAt());
        spec = t.city() == null ? spec.bindNull("city", String.class) : spec.bind("city", t.city());
        spec = t.startsOn() == null ? spec.bindNull("starts", LocalDate.class) : spec.bind("starts", t.startsOn());
        spec = t.endsOn() == null ? spec.bindNull("ends", LocalDate.class) : spec.bind("ends", t.endsOn());
        return spec.fetch().rowsUpdated().thenReturn(t);
    }

    @Override
    public Mono<Tournament> update(Tournament t) {
        var spec = db.sql("UPDATE tournaments SET name = :name, city = :city, starts_on = :starts, ends_on = :ends, status = :status, version = version + 1, updated_at = :updated WHERE id = :id AND version = :version")
            .bind("id", t.id()).bind("name", t.name()).bind("status", t.status().name()).bind("updated", t.updatedAt()).bind("version", t.version());
        spec = t.city() == null ? spec.bindNull("city", String.class) : spec.bind("city", t.city());
        spec = t.startsOn() == null ? spec.bindNull("starts", LocalDate.class) : spec.bind("starts", t.startsOn());
        spec = t.endsOn() == null ? spec.bindNull("ends", LocalDate.class) : spec.bind("ends", t.endsOn());
        return spec.fetch().rowsUpdated().flatMap(rows -> rows == 0
            ? Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.OPTIMISTIC_LOCKING_CONFLICT, "This tournament was changed since you opened it. Reload and try again."))
            : Mono.just(t.withVersion(t.version() + 1)));
    }

    @Override
    public Flux<Entry> teams(UUID tournamentId) {
        return db.sql("SELECT team_id, seed FROM tournament_teams WHERE tournament_id = :t ORDER BY seed").bind("t", tournamentId)
            .map((r, m) -> new Entry(r.get("team_id", UUID.class), r.get("seed", Integer.class))).all();
    }

    @Override
    public Mono<Void> addTeam(UUID tournamentId, UUID teamId, int seed) {
        return db.sql("INSERT INTO tournament_teams (tournament_id, team_id, seed) VALUES (:t, :team, :seed)").bind("t", tournamentId).bind("team", teamId).bind("seed", seed)
            .fetch().rowsUpdated().then()
            .onErrorMap(DuplicateKeyException.class, e -> new CricketDomainException(CricketErrorCode.ALREADY_A_MEMBER, "That team is already in this tournament."));
    }

    @Override
    public Mono<Void> removeTeam(UUID tournamentId, UUID teamId) {
        return db.sql("DELETE FROM tournament_teams WHERE tournament_id = :t AND team_id = :team").bind("t", tournamentId).bind("team", teamId).fetch().rowsUpdated()
            .then(teams(tournamentId).collectList().flatMap(list -> {
                // Close the gap: seeds stay 1..n in the same order (moved out of the way first, because seeds are unique).
                var shift = db.sql("UPDATE tournament_teams SET seed = seed + 1000 WHERE tournament_id = :t").bind("t", tournamentId).fetch().rowsUpdated();
                return shift.thenMany(Flux.range(0, list.size()).concatMap(i -> db.sql("UPDATE tournament_teams SET seed = :seed WHERE tournament_id = :t AND team_id = :team")
                    .bind("seed", i + 1).bind("t", tournamentId).bind("team", list.get(i).teamId()).fetch().rowsUpdated())).then();
            }));
    }

    @Override
    public Flux<Fixture> fixtures(UUID tournamentId) {
        return db.sql("SELECT id, tournament_id, round, position, team_a_id, team_b_id, match_id, decided_winner_id, decided_reason, decided_at FROM tournament_fixtures WHERE tournament_id = :t ORDER BY round, position")
            .bind("t", tournamentId).map((r, m) -> fixture(r)).all();
    }

    @Override
    public Mono<Fixture> findFixture(UUID fixtureId) {
        return db.sql("SELECT id, tournament_id, round, position, team_a_id, team_b_id, match_id, decided_winner_id, decided_reason, decided_at FROM tournament_fixtures WHERE id = :id")
            .bind("id", fixtureId).map((r, m) -> fixture(r)).one();
    }

    @Override
    public Mono<Void> addFixture(Fixture f) {
        var spec = db.sql("INSERT INTO tournament_fixtures (id, tournament_id, round, position, team_a_id, team_b_id, match_id) VALUES (:id, :t, :round, :pos, :a, :b, :m)")
            .bind("id", f.id()).bind("t", f.tournamentId()).bind("round", f.round()).bind("pos", f.position()).bind("a", f.teamA());
        spec = f.teamB() == null ? spec.bindNull("b", UUID.class) : spec.bind("b", f.teamB());
        spec = f.matchId() == null ? spec.bindNull("m", UUID.class) : spec.bind("m", f.matchId());
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Void> decide(UUID fixtureId, UUID winnerTeamId, String reason, UUID decidedBy, Instant at) {
        return db.sql("UPDATE tournament_fixtures SET decided_winner_id = :w, decided_reason = :r, decided_by = :by, decided_at = :at WHERE id = :id")
            .bind("w", winnerTeamId).bind("r", reason).bind("by", decidedBy).bind("at", at).bind("id", fixtureId).fetch().rowsUpdated().then();
    }

    @Override
    public Flux<Leaderboards.Stat> statRows(UUID tournamentId) {
        return db.sql("""
                SELECT s.match_id, s.player_id, p.name, s.runs, s.balls, s.fours, s.sixes, s.balls_bowled, s.runs_conceded, s.wickets, s.maidens, s.catches, s.stumpings, s.run_outs
                  FROM player_match_stats s
                  JOIN tournament_fixtures f ON f.match_id = s.match_id
                  JOIN matches m ON m.id = s.match_id AND m.status = 'COMPLETED'
                  JOIN players p ON p.id = s.player_id
                 WHERE f.tournament_id = :t
                 ORDER BY f.round, f.position, s.player_id""")
            .bind("t", tournamentId)
            .map((r, m) -> new Leaderboards.Stat(r.get("match_id", UUID.class), r.get("player_id", UUID.class), r.get("name", String.class), r.get("runs", Integer.class),
                r.get("balls", Integer.class), r.get("fours", Integer.class), r.get("sixes", Integer.class), r.get("balls_bowled", Integer.class), r.get("runs_conceded", Integer.class),
                r.get("wickets", Integer.class), r.get("maidens", Integer.class), r.get("catches", Integer.class), r.get("stumpings", Integer.class), r.get("run_outs", Integer.class))).all();
    }

    @Override
    public Mono<UUID> tournamentOfMatch(UUID matchId) {
        return db.sql("SELECT tournament_id FROM tournament_fixtures WHERE match_id = :m").bind("m", matchId).map((r, m) -> r.get("tournament_id", UUID.class)).one();
    }

    private static Fixture fixture(Row r) {
        return new Fixture(r.get("id", UUID.class), r.get("tournament_id", UUID.class), r.get("round", Integer.class), r.get("position", Integer.class), r.get("team_a_id", UUID.class),
            r.get("team_b_id", UUID.class), r.get("match_id", UUID.class), r.get("decided_winner_id", UUID.class), r.get("decided_reason", String.class), r.get("decided_at", Instant.class));
    }

    private static Tournament map(Row r) {
        return new Tournament(r.get("id", UUID.class), r.get("name", String.class), r.get("organiser_id", UUID.class), r.get("city", String.class), r.get("starts_on", LocalDate.class),
            r.get("ends_on", LocalDate.class), Tournament.Format.valueOf(r.get("format", String.class)), r.get("overs", Integer.class), BallType.valueOf(r.get("ball_type", String.class)),
            r.get("balls_per_over", Integer.class), r.get("players_per_side", Integer.class),
            new PointsTable.Rules(r.get("points_win", Integer.class), r.get("points_tie", Integer.class), r.get("points_no_result", Integer.class)),
            Tournament.Status.valueOf(r.get("status", String.class)), r.get("version", Integer.class), r.get("created_at", Instant.class), r.get("updated_at", Instant.class));
    }
}
