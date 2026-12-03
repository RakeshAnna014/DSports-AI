package com.dsports.cricket.domain.tournament;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The tournament's leaderboards and awards, worked out from each player's stored figures for each finished match of the tournament (the stats projection of the ball log).
 * Pure code: the same rows always give the same lists, and every tie is broken by a written rule ending in the player id, so the order never changes between calls.
 *
 * <p>Strike rate and economy only count players with enough balls (the minimum is configuration), so a batter who faced one ball and hit a six is not the best striker.
 * The player-of-the-match and player-of-the-tournament points use the weights in configuration; the breakdown of every award is returned so the reason is always shown.
 */
public final class Leaderboards {

    private Leaderboards() {
    }

    /** One player's figures in one finished match. */
    public record Stat(UUID matchId, UUID playerId, String name, int runs, int balls, int fours, int sixes, int ballsBowled, int runsConceded, int wickets, int maidens,
                       int catches, int stumpings, int runOuts) {
    }

    /** Written in configuration, so organisers can see them: how much each action is worth for the player awards. */
    public record AwardWeights(int run, int four, int six, int wicket, int maiden, int catchTaken, int stumping, int runOut) {
        public static AwardWeights standard() {
            return new AwardWeights(1, 1, 2, 25, 8, 10, 12, 10);
        }
    }

    public record Qualifiers(int minBallsFaced, int minBallsBowled, int top, int ballsPerOver) {
    }

    public record Entry(int rank, UUID playerId, String name, BigDecimal value, int runs, int balls, int wickets, int ballsBowled, int runsConceded, int sixes) {
    }

    public record Boards(List<Entry> mostRuns, List<Entry> mostWickets, List<Entry> mostSixes, List<Entry> bestStrikeRate, List<Entry> bestEconomy) {
    }

    public record Award(UUID playerId, String name, int points, Map<String, Integer> breakdown, UUID matchId) {
    }

    private record Total(UUID playerId, String name, int runs, int balls, int sixes, int ballsBowled, int runsConceded, int wickets) {
    }

    public static Boards boards(List<Stat> rows, Qualifiers q) {
        var totals = new LinkedHashMap<UUID, Total>();
        for (var r : rows) {
            totals.merge(r.playerId(), new Total(r.playerId(), r.name(), r.runs(), r.balls(), r.sixes(), r.ballsBowled(), r.runsConceded(), r.wickets()),
                (a, b) -> new Total(a.playerId(), a.name(), a.runs() + b.runs(), a.balls() + b.balls(), a.sixes() + b.sixes(), a.ballsBowled() + b.ballsBowled(),
                    a.runsConceded() + b.runsConceded(), a.wickets() + b.wickets()));
        }
        var all = new ArrayList<>(totals.values());
        var mostRuns = rank(all.stream().filter(t -> t.runs() > 0).sorted(Comparator.comparingInt(Total::runs).reversed()
            .thenComparing(Comparator.comparingInt(Total::balls)).thenComparing(Total::name).thenComparing(Total::playerId)).toList(), t -> BigDecimal.valueOf(t.runs()), q.top());
        var mostWickets = rank(all.stream().filter(t -> t.wickets() > 0).sorted(Comparator.comparingInt(Total::wickets).reversed()
            .thenComparing(Comparator.comparingInt(Total::runsConceded)).thenComparing(Total::name).thenComparing(Total::playerId)).toList(), t -> BigDecimal.valueOf(t.wickets()), q.top());
        var mostSixes = rank(all.stream().filter(t -> t.sixes() > 0).sorted(Comparator.comparingInt(Total::sixes).reversed()
            .thenComparing(Comparator.comparingInt(Total::runs).reversed()).thenComparing(Total::name).thenComparing(Total::playerId)).toList(), t -> BigDecimal.valueOf(t.sixes()), q.top());
        var bestStrikeRate = rank(all.stream().filter(t -> t.balls() >= Math.max(1, q.minBallsFaced()))
            .sorted(Comparator.comparing((Total t) -> strikeRate(t)).reversed().thenComparing(Comparator.comparingInt(Total::runs).reversed()).thenComparing(Total::name).thenComparing(Total::playerId))
            .toList(), Leaderboards::strikeRate, q.top());
        var bestEconomy = rank(all.stream().filter(t -> t.ballsBowled() >= Math.max(1, q.minBallsBowled()))
            .sorted(Comparator.comparing((Total t) -> economy(t, q.ballsPerOver())).thenComparing(Comparator.comparingInt(Total::wickets).reversed()).thenComparing(Total::name).thenComparing(Total::playerId))
            .toList(), t -> economy(t, q.ballsPerOver()), q.top());
        return new Boards(mostRuns, mostWickets, mostSixes, bestStrikeRate, bestEconomy);
    }

    private static BigDecimal strikeRate(Total t) {
        return t.balls() == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(t.runs() * 100L).divide(BigDecimal.valueOf(t.balls()), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal economy(Total t, int ballsPerOver) {
        return t.ballsBowled() == 0 ? BigDecimal.ZERO : BigDecimal.valueOf((long) t.runsConceded() * ballsPerOver).divide(BigDecimal.valueOf(t.ballsBowled()), 2, RoundingMode.HALF_UP);
    }

    /** Ranks 1, 2, 3 ...; equal values share a rank (and the next rank skips), but the list order is still the written tie-break order. */
    private static List<Entry> rank(List<Total> sorted, java.util.function.Function<Total, BigDecimal> value, int top) {
        var out = new ArrayList<Entry>();
        BigDecimal previous = null;
        int rank = 0;
        for (int i = 0; i < sorted.size() && i < top; i++) {
            var t = sorted.get(i);
            var v = value.apply(t);
            if (previous == null || v.compareTo(previous) != 0) {
                rank = i + 1;
            }
            previous = v;
            out.add(new Entry(rank, t.playerId(), t.name(), v, t.runs(), t.balls(), t.wickets(), t.ballsBowled(), t.runsConceded(), t.sixes()));
        }
        return out;
    }

    // ---- awards ----

    public static Map<String, Integer> breakdown(Stat s, AwardWeights w) {
        var parts = new LinkedHashMap<String, Integer>();
        put(parts, "runs", s.runs() * w.run());
        put(parts, "fours", s.fours() * w.four());
        put(parts, "sixes", s.sixes() * w.six());
        put(parts, "wickets", s.wickets() * w.wicket());
        put(parts, "maidens", s.maidens() * w.maiden());
        put(parts, "catches", s.catches() * w.catchTaken());
        put(parts, "stumpings", s.stumpings() * w.stumping());
        put(parts, "run outs", s.runOuts() * w.runOut());
        return parts;
    }

    private static void put(Map<String, Integer> parts, String key, int points) {
        if (points != 0) {
            parts.put(key, points);
        }
    }

    public static int points(Stat s, AwardWeights w) {
        return breakdown(s, w).values().stream().mapToInt(Integer::intValue).sum();
    }

    /** The best performer of one match; empty when nobody has any points. Ties: more runs, more wickets, then the player id. */
    public static java.util.Optional<Award> playerOfTheMatch(List<Stat> rowsOfOneMatch, AwardWeights w) {
        return rowsOfOneMatch.stream().filter(s -> points(s, w) > 0)
            .max(Comparator.comparingInt((Stat s) -> points(s, w)).thenComparingInt(Stat::runs).thenComparingInt(Stat::wickets).thenComparing(Stat::playerId, Comparator.reverseOrder()))
            .map(s -> new Award(s.playerId(), s.name(), points(s, w), breakdown(s, w), s.matchId()));
    }

    /** The best performer of the whole tournament: every match's points added up per player. */
    public static java.util.Optional<Award> playerOfTheTournament(List<Stat> rows, AwardWeights w) {
        var merged = new LinkedHashMap<UUID, Stat>();
        for (var r : rows) {
            merged.merge(r.playerId(), r, (a, b) -> new Stat(null, a.playerId(), a.name(), a.runs() + b.runs(), a.balls() + b.balls(), a.fours() + b.fours(), a.sixes() + b.sixes(),
                a.ballsBowled() + b.ballsBowled(), a.runsConceded() + b.runsConceded(), a.wickets() + b.wickets(), a.maidens() + b.maidens(), a.catches() + b.catches(),
                a.stumpings() + b.stumpings(), a.runOuts() + b.runOuts()));
        }
        return playerOfTheMatch(new ArrayList<>(merged.values()), w).map(a -> new Award(a.playerId(), a.name(), a.points(), a.breakdown(), null));
    }
}
