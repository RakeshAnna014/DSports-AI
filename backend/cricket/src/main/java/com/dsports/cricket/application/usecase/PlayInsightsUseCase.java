package com.dsports.cricket.application.usecase;

import com.dsports.cricket.application.port.PlayInsightsPort;
import com.dsports.cricket.application.port.PlayInsightsPort.FinishedMatch;
import com.dsports.cricket.application.port.ScoringStore;
import com.dsports.cricket.application.port.TeamRepository;
import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.MatchStatus;
import com.dsports.cricket.domain.model.Team;
import com.dsports.cricket.domain.rules.MatchResultCalculator;
import com.dsports.cricket.domain.scoring.MatchScore;
import com.dsports.cricket.domain.tournament.Standings;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Facts for the assistant about a team's record and about two teams' results against each other, and a public search of players who have a public statistics page.
 * Everything is worked out from the scored matches; a team's insights and a head-to-head are shown only to someone who can see one of the teams (a stranger gets "not found").
 * Names and numbers only.
 */
public class PlayInsightsUseCase {

    private static final int MATCH_WINDOW = 50;
    private static final int RECENT = 5;

    private final PlayInsightsPort port;
    private final TeamRepository teams;
    private final ScoringStore scoring;

    public PlayInsightsUseCase(PlayInsightsPort port, TeamRepository teams, ScoringStore scoring) {
        this.port = port;
        this.teams = teams;
        this.scoring = scoring;
    }

    public record PlayerRef(UUID id, String name) {
    }

    public record TeamRef(UUID id, String name) {
    }

    /** One finished match from a team's point of view: {@code outcome} is WON, LOST, TIED or NO_RESULT. */
    public record RecentResult(UUID matchId, String opponent, String outcome, String text, Instant at) {
    }

    public record Leader(UUID playerId, String name, int value) {
    }

    public record TeamInsights(TeamRef team, int played, int won, int lost, int tied, int noResult, List<RecentResult> recent, Leader topRunScorer, Leader topWicketTaker) {
    }

    public record Meeting(UUID matchId, String winner, String text, Instant at) {
    }

    public record HeadToHead(TeamRef teamA, TeamRef teamB, int played, int teamAWins, int teamBWins, int ties, int noResults, List<Meeting> meetings) {
    }

    public Flux<PlayerRef> publicPlayers(String name) {
        var text = name == null ? "" : name.strip();
        if (text.length() < 3 || text.length() > 40) {
            return Flux.error(new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, "Search for at least 3 letters of a name (at most 40)."));
        }
        return port.publicPlayers(text, 10).map(p -> new PlayerRef(p.id(), p.name()));
    }

    public Mono<TeamInsights> teamInsights(Actor actor, UUID teamId) {
        return visible(actor, Set.of(teamId)).flatMap(team -> port.finishedOfTeam(teamId, MATCH_WINDOW).collectList().flatMap(finished -> outcomes(finished).flatMap(results -> {
            var names = opponentNames(finished, teamId);
            return Mono.zip(names, port.teamLeaders(teamId, finished.stream().map(FinishedMatch::matchId).toList()).collectList()).map(pair -> {
                int won = 0, lost = 0, tied = 0, none = 0;
                var recent = new java.util.ArrayList<RecentResult>();
                for (var m : finished) {
                    var o = results.get(m.matchId());
                    var winner = o.winner();
                    String outcome = o.noResult() ? "NO_RESULT" : o.tie() ? "TIED" : winner.equals(teamId) ? "WON" : "LOST";
                    switch (outcome) {
                        case "WON" -> won++;
                        case "LOST" -> lost++;
                        case "TIED" -> tied++;
                        default -> none++;
                    }
                    if (recent.size() < RECENT) {
                        var opponent = teamId.equals(m.teamA()) ? m.teamB() : m.teamA();
                        recent.add(new RecentResult(m.matchId(), pair.getT1().get(opponent), outcome, o.text(pair.getT1()), m.at()));
                    }
                }
                var leaders = pair.getT2();
                var runs = leaders.stream().filter(l -> l.runs() > 0).max(Comparator.comparingInt(PlayInsightsPort.Leader::runs).thenComparing(PlayInsightsPort.Leader::name, Comparator.reverseOrder()));
                var wickets = leaders.stream().filter(l -> l.wickets() > 0).max(Comparator.comparingInt(PlayInsightsPort.Leader::wickets).thenComparing(PlayInsightsPort.Leader::name, Comparator.reverseOrder()));
                return new TeamInsights(new TeamRef(team.getId(), team.getName()), finished.size(), won, lost, tied, none, recent,
                    runs.map(l -> new Leader(l.playerId(), l.name(), l.runs())).orElse(null), wickets.map(l -> new Leader(l.playerId(), l.name(), l.wickets())).orElse(null));
            });
        })));
    }

    public Mono<HeadToHead> headToHead(Actor actor, UUID a, UUID b) {
        if (a.equals(b)) {
            return Mono.error(new CricketDomainException(CricketErrorCode.INVALID_TEAMS, "Choose two different teams."));
        }
        return visible(actor, Set.of(a, b)).then(Mono.zip(teams.findById(a), teams.findById(b))
            .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.TEAM_NOT_FOUND, "Team not found"))))
            .flatMap(pair -> port.finishedBetween(a, b, MATCH_WINDOW).collectList().flatMap(finished -> outcomes(finished).map(results -> {
                var names = Map.of(a, pair.getT1().getName(), b, pair.getT2().getName());
                int aWins = 0, bWins = 0, ties = 0, none = 0;
                var meetings = new java.util.ArrayList<Meeting>();
                for (var m : finished) {
                    var o = results.get(m.matchId());
                    if (o.noResult()) {
                        none++;
                    } else if (o.tie()) {
                        ties++;
                    } else if (o.winner().equals(a)) {
                        aWins++;
                    } else {
                        bWins++;
                    }
                    if (meetings.size() < RECENT) {
                        meetings.add(new Meeting(m.matchId(), o.noResult() || o.tie() ? null : names.get(o.winner()), o.text(names), m.at()));
                    }
                }
                return new HeadToHead(new TeamRef(a, names.get(a)), new TeamRef(b, names.get(b)), finished.size(), aWins, bWins, ties, none, meetings);
            })));
    }

    public record FeedResult(UUID matchId, String teamA, String teamB, String text, Instant at) {
    }

    /** The latest finished matches of these teams, worded the same way as everywhere else. Used by the follow feed; the caller has already checked the teams may be followed. */
    public Flux<FeedResult> feedResults(java.util.Collection<UUID> teamIds, int limit) {
        return port.finishedOfTeams(teamIds, limit).collectList().flatMap(finished -> outcomes(finished).flatMap(results -> {
            var ids = finished.stream().flatMap(m -> java.util.stream.Stream.of(m.teamA(), m.teamB())).collect(Collectors.toSet());
            return Flux.fromIterable(ids).concatMap(teams::findById).collectMap(Team::getId, Team::getName).map(names -> finished.stream()
                .map(m -> new FeedResult(m.matchId(), names.get(m.teamA()), names.get(m.teamB()), results.get(m.matchId()).text(names), m.at())).toList());
        })).flatMapMany(Flux::fromIterable);
    }

    // ---- helpers ----

    /** The caller must have at least one of these teams among the teams they can see; the first visible one is returned (its name is shown). */
    private Mono<Team> visible(Actor actor, Set<UUID> wanted) {
        return teams.findMine(actor.id()).filter(t -> wanted.contains(t.getId())).next()
            .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.TEAM_NOT_FOUND, "Team not found")));
    }

    private record Outcome(UUID winner, boolean tie, boolean noResult, String how) {
        String text(Map<UUID, String> names) {
            if (noResult) {
                return "No result";
            }
            if (tie) {
                return "Match tied";
            }
            return names.get(winner) + " won" + (how == null ? "" : " by " + how);
        }
    }

    private Mono<Map<UUID, Outcome>> outcomes(List<FinishedMatch> finished) {
        return Flux.fromIterable(finished).concatMap(m -> scoring.snapshot(m.matchId()).map(ScoringStore.Snapshot::score).defaultIfEmpty(MatchScore.empty()).map(score -> Map.entry(m.matchId(), outcome(m, score))))
            .collectMap(Map.Entry::getKey, Map.Entry::getValue);
    }

    private static Outcome outcome(FinishedMatch m, MatchScore score) {
        if (m.status() == MatchStatus.COMPLETED && score.innings().size() >= 2) {
            var r = MatchResultCalculator.compute(score.innings().get(0), score.innings().get(1));
            switch (r.type()) {
                case WON_BY_RUNS:
                    return new Outcome(r.winnerTeamId(), false, false, r.margin() + " run" + (r.margin() == 1 ? "" : "s"));
                case WON_BY_WICKETS:
                    return new Outcome(r.winnerTeamId(), false, false, r.margin() + " wicket" + (r.margin() == 1 ? "" : "s"));
                case TIE:
                    return new Outcome(null, true, false, null);
                default:
                    break;
            }
        }
        Optional<UUID> winner = Standings.winner(m.status(), score, null);
        return winner.map(w -> new Outcome(w, false, false, null)).orElse(new Outcome(null, false, true, null));
    }

    private Mono<Map<UUID, String>> opponentNames(List<FinishedMatch> finished, UUID self) {
        var ids = finished.stream().flatMap(m -> java.util.stream.Stream.of(m.teamA(), m.teamB())).collect(Collectors.toSet());
        return Flux.fromIterable(ids).concatMap(teams::findById).collectMap(Team::getId, Team::getName);
    }
}
