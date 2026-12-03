package com.dsports.cricket.application.usecase;

import com.dsports.cricket.application.port.MatchRepository;
import com.dsports.cricket.application.port.ScoringStore;
import com.dsports.cricket.application.port.TeamRepository;
import com.dsports.cricket.application.port.TournamentRepository;
import com.dsports.cricket.application.port.TournamentRepository.Fixture;
import com.dsports.cricket.application.result.TournamentResults.AwardView;
import com.dsports.cricket.application.result.TournamentResults.AwardsView;
import com.dsports.cricket.application.result.TournamentResults.BoardEntry;
import com.dsports.cricket.application.result.TournamentResults.FixtureView;
import com.dsports.cricket.application.result.TournamentResults.LeaderboardsView;
import com.dsports.cricket.application.result.TournamentResults.MatchAwardView;
import com.dsports.cricket.application.result.TournamentResults.Points;
import com.dsports.cricket.application.result.TournamentResults.StandingsView;
import com.dsports.cricket.application.result.TournamentResults.TableRow;
import com.dsports.cricket.application.result.TournamentResults.TeamEntry;
import com.dsports.cricket.application.result.TournamentResults.TeamRef;
import com.dsports.cricket.application.result.TournamentResults.TournamentSummary;
import com.dsports.cricket.application.result.TournamentResults.TournamentView;
import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.BallType;
import com.dsports.cricket.domain.model.Match;
import com.dsports.cricket.domain.model.MatchRules;
import com.dsports.cricket.domain.model.MatchStatus;
import com.dsports.cricket.domain.model.Team;
import com.dsports.cricket.domain.model.TeamStatus;
import com.dsports.cricket.domain.rules.MatchResultCalculator;
import com.dsports.cricket.domain.scoring.MatchScore;
import com.dsports.cricket.domain.tournament.Bracket;
import com.dsports.cricket.domain.tournament.Fixtures;
import com.dsports.cricket.domain.tournament.Leaderboards;
import com.dsports.cricket.domain.tournament.PointsTable;
import com.dsports.cricket.domain.tournament.Standings;
import com.dsports.cricket.domain.tournament.Tournament;
import com.dsports.shared.application.TransactionRunner;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Tournaments. Anyone can read a tournament, its fixtures, table, leaderboards and awards (they hold only team and player names and match figures); only the organiser changes
 * anything. Every fixture is an ordinary match made for the two teams, with the organiser as its creator, so the usual toss, playing XI, scoring and 24-hour lock all apply.
 * Standings, leaderboards and awards are worked out on every read from the scored matches (never stored), so a finished result updates them at once and a locked one can never change.
 */
public class TournamentUseCase {

    private static final int PAGE_MAX = 100;

    private final TournamentRepository tournaments;
    private final TeamRepository teams;
    private final MatchRepository matches;
    private final ManageMatchesUseCase matchSetup;
    private final ScoringStore scoring;
    private final TransactionRunner tx;
    private final Clock clock;
    private final Leaderboards.AwardWeights weights;
    private final Leaderboards.Qualifiers qualifiers;

    public TournamentUseCase(TournamentRepository tournaments, TeamRepository teams, MatchRepository matches, ManageMatchesUseCase matchSetup, ScoringStore scoring,
                             TransactionRunner tx, Clock clock, Leaderboards.AwardWeights weights, Leaderboards.Qualifiers qualifiers) {
        this.tournaments = tournaments;
        this.teams = teams;
        this.matches = matches;
        this.matchSetup = matchSetup;
        this.scoring = scoring;
        this.tx = tx;
        this.clock = clock;
        this.weights = weights;
        this.qualifiers = qualifiers;
    }

    public record CreateCommand(String name, String city, LocalDate startsOn, LocalDate endsOn, Tournament.Format format, int overs, BallType ballType, Integer ballsPerOver,
                                Integer playersPerSide, Points points) {
    }

    // ---- setup (organiser) ----------------------------------------------------------------------------------------

    public Mono<TournamentView> create(Actor actor, CreateCommand c) {
        return Mono.defer(() -> {
            var rules = c.points() == null ? null : new PointsTable.Rules(c.points().win(), c.points().tie(), c.points().noResult());
            var tournament = Tournament.create(actor.id(), c.name(), c.city(), c.startsOn(), c.endsOn(), c.format(), c.overs(), c.ballType(), c.ballsPerOver(), c.playersPerSide(), rules, clock.instant());
            return tournaments.create(tournament);
        }).flatMap(t -> view(t, actor.id()));
    }

    public Mono<TournamentView> update(Actor actor, UUID id, String name, String city, LocalDate startsOn, LocalDate endsOn, int expectedVersion) {
        return organiserOf(actor, id).flatMap(t -> {
            if (t.version() != expectedVersion) {
                return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.OPTIMISTIC_LOCKING_CONFLICT, "This tournament was changed since you opened it. Reload and try again."));
            }
            return tournaments.update(t.withDetails(name, city, startsOn, endsOn, clock.instant()));
        }).flatMap(t -> view(t, actor.id()));
    }

    public Mono<TournamentView> addTeam(Actor actor, UUID id, UUID teamId) {
        return organiserOf(actor, id).flatMap(t -> {
            t.requireDraft();
            return teams.findById(teamId)
                .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.TEAM_NOT_FOUND, "Team not found")))
                .flatMap(team -> {
                    if (team.getStatus() == TeamStatus.ARCHIVED) {
                        return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TEAM_ARCHIVED, "An archived team cannot join a tournament"));
                    }
                    return tournaments.teams(id).count().flatMap(n -> tournaments.addTeam(id, teamId, (int) (n + 1))).thenReturn(t);
                });
        }).flatMap(t -> view(t, actor.id()));
    }

    public Mono<TournamentView> removeTeam(Actor actor, UUID id, UUID teamId) {
        return organiserOf(actor, id).flatMap(t -> {
            t.requireDraft();
            return tx.inTransaction(() -> tournaments.removeTeam(id, teamId)).thenReturn(t);
        }).flatMap(t -> view(t, actor.id()));
    }

    /** Makes the fixtures (and a match for each) from the teams in seed order, and starts the tournament. The same teams in the same order always give the same fixtures. */
    public Mono<TournamentView> generateFixtures(Actor actor, UUID id) {
        return organiserOf(actor, id).flatMap(t -> {
            t.requireDraft();
            return tournaments.teams(id).map(TournamentRepository.Entry::teamId).collectList().flatMap(order -> {
                if (order.size() < 2) {
                    return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, "Add at least two teams before making the fixtures."));
                }
                var pairings = t.format() == Tournament.Format.LEAGUE ? Fixtures.roundRobin(order) : Fixtures.knockoutFirstRound(order);
                return tx.inTransaction(() -> createFixtures(t, pairings).then(tournaments.update(t.withStatus(Tournament.Status.ONGOING, clock.instant()))));
            });
        }).flatMap(t -> view(t, actor.id()));
    }

    /** Knockout: when every fixture of the latest round has a winner, makes the next round, or finishes the tournament when one team is left. */
    public Mono<TournamentView> nextRound(Actor actor, UUID id) {
        return organiserOf(actor, id).flatMap(t -> {
            if (t.format() != Tournament.Format.KNOCKOUT) {
                return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, "Only a knockout has rounds to make. A league finishes when every match is played."));
            }
            if (t.status() != Tournament.Status.ONGOING) {
                return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, t.status() == Tournament.Status.DRAFT
                    ? "Make the fixtures first." : "This tournament is already finished."));
            }
            return states(t).flatMap(all -> {
                int last = all.stream().mapToInt(s -> s.fixture().round()).max().orElse(0);
                var inLast = all.stream().filter(s -> s.fixture().round() == last).sorted(Comparator.comparingInt(s -> s.fixture().position())).toList();
                var undecided = inLast.stream().filter(s -> s.winner().isEmpty()).count();
                if (undecided > 0) {
                    return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.ROUND_NOT_FINISHED,
                        undecided + " match" + (undecided == 1 ? " is" : "es are") + " not decided yet. Finish them (or decide a tied or abandoned match) first."));
                }
                var winners = inLast.stream().map(s -> s.winner().orElseThrow()).toList();
                if (Bracket.isFinished(winners)) {
                    return tournaments.update(t.withStatus(Tournament.Status.COMPLETED, clock.instant()));
                }
                var pairings = Bracket.nextRound(last + 1, winners);
                return tx.inTransaction(() -> createFixtures(t, pairings).then(tournaments.update(t.withStatus(Tournament.Status.ONGOING, clock.instant()))));
            });
        }).flatMap(t -> view(t, actor.id()));
    }

    /** League: finishes the tournament once every match has a result. */
    public Mono<TournamentView> complete(Actor actor, UUID id) {
        return organiserOf(actor, id).flatMap(t -> {
            if (t.status() != Tournament.Status.ONGOING) {
                return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, t.status() == Tournament.Status.DRAFT ? "Make the fixtures first." : "This tournament is already finished."));
            }
            if (t.format() == Tournament.Format.KNOCKOUT) {
                return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, "A knockout finishes when its final has a winner: use the next-round step."));
            }
            return states(t).flatMap(all -> {
                long open = all.stream().filter(s -> !s.finished()).count();
                if (open > 0) {
                    return Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.ROUND_NOT_FINISHED, open + " match" + (open == 1 ? " is" : "es are") + " not finished yet."));
                }
                return tournaments.update(t.withStatus(Tournament.Status.COMPLETED, clock.instant()));
            });
        }).flatMap(t -> view(t, actor.id()));
    }

    /** Knockout: names the team that goes through when a match ended tied, was abandoned or had no result. The reason is kept with who decided and when. */
    public Mono<FixtureView> decide(Actor actor, UUID id, UUID fixtureId, UUID winnerTeamId, String reason) {
        return organiserOf(actor, id).flatMap(t -> {
            var why = reason == null ? "" : reason.strip();
            if (why.length() < 3 || why.length() > 200) {
                return Mono.<FixtureView>error(new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, "Say why in a few words (3 to 200 characters), for example: decided by a coin toss."));
            }
            if (t.format() != Tournament.Format.KNOCKOUT) {
                return Mono.<FixtureView>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, "Only a knockout needs a winner decided."));
            }
            return tournaments.findFixture(fixtureId).filter(f -> f.tournamentId().equals(id))
                .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.MATCH_NOT_FOUND, "Fixture not found")))
                .flatMap(f -> state(t, f).flatMap(s -> {
                    if (f.isBye() || !s.finishedWithoutWinner() || f.decidedWinner() != null) {
                        return Mono.<FixtureView>error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_READY, "Only a match that ended tied, was abandoned or had no result can be decided, and only once."));
                    }
                    if (!winnerTeamId.equals(f.teamA()) && !winnerTeamId.equals(f.teamB())) {
                        return Mono.<FixtureView>error(new CricketDomainException(CricketErrorCode.INVALID_TEAMS, "The winner must be one of the two teams of this match."));
                    }
                    return tournaments.decide(fixtureId, winnerTeamId, why, actor.id(), clock.instant())
                        .then(tournaments.findFixture(fixtureId)).flatMap(updated -> state(t, updated)).flatMap(this::fixtureView);
                }));
        });
    }

    // ---- reading (public) -----------------------------------------------------------------------------------------

    public Mono<TournamentView> get(UUID viewer, UUID id) {
        return find(id).flatMap(t -> view(t, viewer));
    }

    public Flux<TournamentSummary> listPublic(String city, Tournament.Status status, int page, int size) {
        int limit = Math.max(1, Math.min(size, PAGE_MAX));
        return tournaments.findPublic(city, status, limit, Math.max(0, page) * limit).concatMap(this::summary);
    }

    public Flux<TournamentSummary> listMine(Actor actor) {
        return tournaments.findByOrganiser(actor.id()).concatMap(this::summary);
    }

    public Flux<FixtureView> fixtures(UUID id) {
        return find(id).flatMapMany(t -> states(t).flatMapMany(Flux::fromIterable).concatMap(this::fixtureView));
    }

    public Mono<StandingsView> table(UUID id) {
        return find(id).flatMap(t -> states(t).flatMap(all -> tournaments.teams(id).collectList().flatMap(entries -> {
            var order = entries.stream().map(TournamentRepository.Entry::teamId).toList();
            var played = all.stream().flatMap(s -> s.played(t.ballsPerOver()).stream()).toList();
            var rows = PointsTable.compute(order, played, t.rules(), t.ballsPerOver());
            return refs(order).map(names -> {
                var out = new ArrayList<TableRow>();
                for (int i = 0; i < rows.size(); i++) {
                    var r = rows.get(i);
                    out.add(new TableRow(i + 1, names.get(r.team()), r.played(), r.won(), r.lost(), r.tied(), r.noResult(), r.points(), r.netRunRate()));
                }
                return new StandingsView(out, new Points(t.rules().win(), t.rules().tie(), t.rules().noResult()), standingsNote(t));
            });
        })));
    }

    public Mono<LeaderboardsView> leaderboards(UUID id) {
        return find(id).flatMap(t -> tournaments.statRows(id).collectList().map(rows -> {
            var b = Leaderboards.boards(rows, new Leaderboards.Qualifiers(qualifiers.minBallsFaced(), qualifiers.minBallsBowled(), qualifiers.top(), t.ballsPerOver()));
            return new LeaderboardsView(entries(b.mostRuns()), entries(b.mostWickets()), entries(b.mostSixes()), entries(b.bestStrikeRate()), entries(b.bestEconomy()),
                qualifiers.minBallsFaced(), qualifiers.minBallsBowled());
        }));
    }

    public Mono<AwardsView> awards(UUID id) {
        return find(id).flatMap(t -> Mono.zip(tournaments.statRows(id).collectList(), tournaments.fixtures(id).collectList()).flatMap(pair -> {
            var rows = pair.getT1();
            var teamIds = pair.getT2().stream().flatMap(f -> java.util.stream.Stream.of(f.teamA(), f.teamB())).filter(java.util.Objects::nonNull).toList();
            return refs(teamIds).map(names -> {
                var byMatch = rows.stream().collect(Collectors.groupingBy(Leaderboards.Stat::matchId, LinkedHashMap::new, Collectors.toList()));
                var perMatch = new ArrayList<MatchAwardView>();
                for (var f : pair.getT2()) {
                    if (f.matchId() == null || !byMatch.containsKey(f.matchId())) {
                        continue;
                    }
                    Leaderboards.playerOfTheMatch(byMatch.get(f.matchId()), weights).ifPresent(a -> perMatch.add(new MatchAwardView(f.id(), f.matchId(), f.round(), names.get(f.teamA()), names.get(f.teamB()), award(a))));
                }
                var best = Leaderboards.playerOfTheTournament(rows, weights).map(TournamentUseCase::award).orElse(null);
                return new AwardsView(best, perMatch, weightMap());
            });
        }));
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    private Mono<Tournament> find(UUID id) {
        return tournaments.findById(id).switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.TOURNAMENT_NOT_FOUND, "Tournament not found")));
    }

    private Mono<Tournament> organiserOf(Actor actor, UUID id) {
        return find(id).flatMap(t -> t.isOrganiser(actor.id()) ? Mono.just(t)
            : Mono.<Tournament>error(new CricketDomainException(CricketErrorCode.NOT_ALLOWED, "Only the organiser can change this tournament.")));
    }

    private Mono<Void> createFixtures(Tournament t, List<Fixtures.Pairing> pairings) {
        var settings = new Match.Settings(t.overs(), t.ballType(), new MatchRules(t.ballsPerOver(), t.playersPerSide(), null, 1, 1, true, false), null, t.city(), null);
        return Flux.fromIterable(pairings).concatMap(p -> {
            if (p.isBye()) {
                return tournaments.addFixture(new Fixture(UUID.randomUUID(), t.id(), p.round(), p.position(), p.a(), null, null, null, null, null));
            }
            return matchSetup.createFixtureMatch(t.organiserId(), p.a(), p.b(), settings)
                .flatMap(match -> tournaments.addFixture(new Fixture(UUID.randomUUID(), t.id(), p.round(), p.position(), p.a(), p.b(), match.getId(), null, null, null)));
        }).then();
    }

    /** A fixture with what the match has done so far. */
    private record State(Fixture fixture, MatchStatus status, MatchScore score, java.time.Instant scheduledAt, boolean knockout) {

        boolean finishedOutright() {
            return status == MatchStatus.COMPLETED || status == MatchStatus.ABANDONED || status == MatchStatus.NO_RESULT;
        }

        Optional<UUID> winner() {
            if (fixture.isBye()) {
                return Optional.of(fixture.teamA());
            }
            return Standings.winner(status, score, fixture.decidedWinner());
        }

        boolean finishedWithoutWinner() {
            return finishedOutright() && Standings.winner(status, score, null).isEmpty();
        }

        /** Played to the end for the league: a result, a tie or a no result all count. */
        boolean finished() {
            return fixture.isBye() || finishedOutright();
        }

        Optional<PointsTable.Played> played(int ballsPerOver) {
            return fixture.isBye() ? Optional.empty() : Standings.played(fixture.teamA(), fixture.teamB(), status, score, ballsPerOver);
        }
    }

    private Mono<State> state(Tournament t, Fixture f) {
        if (f.isBye()) {
            return Mono.just(new State(f, MatchStatus.COMPLETED, null, null, t.format() == Tournament.Format.KNOCKOUT));
        }
        return matches.findById(f.matchId()).flatMap(m -> scoring.snapshot(f.matchId()).map(ScoringStore.Snapshot::score).defaultIfEmpty(MatchScore.empty())
            .map(score -> new State(f, m.getStatus(), score, m.getSettings().scheduledAt(), t.format() == Tournament.Format.KNOCKOUT)));
    }

    private Mono<List<State>> states(Tournament t) {
        return tournaments.fixtures(t.id()).concatMap(f -> state(t, f)).collectList();
    }

    private Mono<Map<UUID, TeamRef>> refs(java.util.Collection<UUID> ids) {
        return Flux.fromIterable(new java.util.LinkedHashSet<>(ids)).concatMap(teams::findById)
            .collectMap(Team::getId, team -> new TeamRef(team.getId(), team.getName()), HashMap::new).map(m -> (Map<UUID, TeamRef>) m);
    }

    private Mono<FixtureView> fixtureView(State s) {
        var f = s.fixture();
        return refs(java.util.stream.Stream.of(f.teamA(), f.teamB()).filter(java.util.Objects::nonNull).toList()).map(names -> {
            var winner = s.winner().map(names::get).orElse(null);
            String state;
            String summary = null;
            if (f.isBye()) {
                state = "BYE";
                summary = names.get(f.teamA()).name() + " goes through without playing";
            } else if (s.status().isLive()) {
                state = "LIVE";
                summary = "In progress";
            } else if (s.finishedOutright()) {
                state = s.knockout() && winner == null ? "NEEDS_DECISION" : "FINISHED";
                summary = resultText(s, names, winner);
            } else {
                state = "UPCOMING";
            }
            return new FixtureView(f.id(), f.round(), f.position(), names.get(f.teamA()), f.teamB() == null ? null : names.get(f.teamB()), state, f.matchId(), summary, winner, s.scheduledAt(), f.decidedReason());
        });
    }

    private static String resultText(State s, Map<UUID, TeamRef> names, TeamRef winner) {
        if (s.score() != null && s.status() == MatchStatus.COMPLETED && s.score().innings().size() >= 2) {
            var r = MatchResultCalculator.compute(s.score().innings().get(0), s.score().innings().get(1));
            switch (r.type()) {
                case WON_BY_RUNS:
                    return names.get(r.winnerTeamId()).name() + " won by " + r.margin() + " run" + (r.margin() == 1 ? "" : "s");
                case WON_BY_WICKETS:
                    return names.get(r.winnerTeamId()).name() + " won by " + r.margin() + " wicket" + (r.margin() == 1 ? "" : "s");
                case TIE:
                    return winner != null ? "Match tied; " + winner.name() + " go through (" + s.fixture().decidedReason() + ")" : "Match tied";
                default:
                    break;
            }
        }
        return winner != null ? "No result; " + winner.name() + " go through (" + s.fixture().decidedReason() + ")" : "No result";
    }

    private Mono<TournamentView> view(Tournament t, UUID viewer) {
        return Mono.zip(tournaments.teams(t.id()).collectList(), states(t)).flatMap(pair -> {
            var entries = pair.getT1();
            var all = pair.getT2();
            return refs(entries.stream().map(TournamentRepository.Entry::teamId).toList()).flatMap(names -> {
                var teamEntries = entries.stream().map(e -> new TeamEntry(e.teamId(), names.get(e.teamId()).name(), e.seed())).toList();
                int finished = (int) all.stream().filter(State::finished).count();
                Mono<TeamRef> champion = t.status() == Tournament.Status.COMPLETED ? champion(t, all, entries, names) : Mono.empty();
                return champion.map(Optional::of).defaultIfEmpty(Optional.empty()).map(c -> new TournamentView(t.id(), t.name(), t.city(), t.startsOn(), t.endsOn(), t.format(), t.overs(),
                    t.ballType().name(), t.ballsPerOver(), t.playersPerSide(), new Points(t.rules().win(), t.rules().tie(), t.rules().noResult()), t.status(), t.version(),
                    t.isOrganiser(viewer), teamEntries, all.size(), finished, c.orElse(null), t.createdAt()));
            });
        });
    }

    private Mono<TeamRef> champion(Tournament t, List<State> all, List<TournamentRepository.Entry> entries, Map<UUID, TeamRef> names) {
        if (t.format() == Tournament.Format.KNOCKOUT) {
            int last = all.stream().mapToInt(s -> s.fixture().round()).max().orElse(0);
            return Mono.justOrEmpty(all.stream().filter(s -> s.fixture().round() == last).findFirst().flatMap(State::winner).map(names::get));
        }
        var order = entries.stream().map(TournamentRepository.Entry::teamId).toList();
        var rows = PointsTable.compute(order, all.stream().flatMap(s -> s.played(t.ballsPerOver()).stream()).toList(), t.rules(), t.ballsPerOver());
        return rows.isEmpty() ? Mono.empty() : Mono.just(names.get(rows.get(0).team()));
    }

    private Mono<TournamentSummary> summary(Tournament t) {
        return tournaments.teams(t.id()).count().map(n -> new TournamentSummary(t.id(), t.name(), t.city(), t.startsOn(), t.endsOn(), t.format(), t.overs(), t.status(), n.intValue()));
    }

    private static List<BoardEntry> entries(List<Leaderboards.Entry> list) {
        return list.stream().map(BoardEntry::of).toList();
    }

    private static AwardView award(Leaderboards.Award a) {
        return new AwardView(a.playerId(), a.name(), a.points(), a.breakdown());
    }

    private Map<String, Integer> weightMap() {
        var m = new LinkedHashMap<String, Integer>();
        m.put("run", weights.run());
        m.put("four", weights.four());
        m.put("six", weights.six());
        m.put("wicket", weights.wicket());
        m.put("maiden", weights.maiden());
        m.put("catch", weights.catchTaken());
        m.put("stumping", weights.stumping());
        m.put("run out", weights.runOut());
        return m;
    }

    private static String standingsNote(Tournament t) {
        return "Points: " + t.rules().win() + " for a win, " + t.rules().tie() + " for a tie, " + t.rules().noResult() + " for no result. Ties are broken by wins, then net run rate, then the result between the two teams.";
    }
}
