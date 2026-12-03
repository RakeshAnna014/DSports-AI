package com.dsports.cricket.application.result;

import com.dsports.cricket.domain.scoring.MatchAnalytics;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The facts of a started match, worked out in code from its scorecard and analytics: the result, each innings, the top batters and bowlers, the biggest partnership and the
 * turning-point over. These are the only things the assistant may say about a match: it can re-word them, and every number in its text must be one of these. Names and numbers
 * only (the same as the public scorecard). Nothing is guessed: a fact that does not exist (no wicket taken, no completed over) is simply absent.
 */
public record MatchSummaryFacts(UUID matchId, String status, String teamA, String teamB, int overs, String city, String venue, String resultText, String winner,
                                List<InningsFact> innings, List<BatterFact> topBatters, List<BowlerFact> topBowlers, PartnershipFact bestPartnership, TurningPoint turningPoint) {

    public record InningsFact(int number, String battingTeam, int runs, int wickets, String overs, BigDecimal runRate) {
    }

    public record BatterFact(String name, String team, int runs, int balls, int fours, int sixes, boolean notOut) {
    }

    public record BowlerFact(String name, String team, String overs, int wickets, int runs, int maidens) {
    }

    public record PartnershipFact(int innings, String batterA, String batterB, int runs, int balls, boolean unbroken) {
    }

    /** The over that moved the match most: the one with the highest "runs plus ten for each wicket". Only completed overs count. */
    public record TurningPoint(int innings, int over, int runs, int wickets, String bowler) {
    }

    private static final int WICKET_WEIGHT = 10;

    public static MatchSummaryFacts of(PublicScorecard card, PublicAnalytics analytics) {
        var innings = card.innings().stream().map(i -> new InningsFact(i.number(), i.battingTeam(), i.runs(), i.wickets(), i.overs(), i.runRate())).toList();

        var batters = new ArrayList<BatterFact>();
        var bowlers = new ArrayList<BowlerFact>();
        for (var i : card.innings()) {
            i.batters().stream().filter(b -> b.balls() > 0 || b.runs() > 0)
                .forEach(b -> batters.add(new BatterFact(b.name(), i.battingTeam(), b.runs(), b.balls(), b.fours(), b.sixes(), b.notOut())));
            i.bowlers().forEach(b -> bowlers.add(new BowlerFact(b.name(), i.bowlingTeam(), b.overs(), b.wickets(), b.runs(), b.maidens())));
        }
        var topBatters = batters.stream().filter(b -> b.runs() > 0)
            .sorted(Comparator.comparingInt(BatterFact::runs).reversed().thenComparingInt(BatterFact::balls).thenComparing(BatterFact::name)).limit(3).toList();
        var topBowlers = bowlers.stream().filter(b -> b.wickets() > 0)
            .sorted(Comparator.comparingInt(BowlerFact::wickets).reversed().thenComparingInt(BowlerFact::runs).thenComparing(BowlerFact::name)).limit(2).toList();

        PartnershipFact best = null;
        TurningPoint turning = null;
        int bestScore = -1;
        for (var inn : analytics.innings()) {
            for (var p : inn.partnerships()) {
                if (best == null || p.runs() > best.runs()) {
                    best = new PartnershipFact(inn.number(), p.batterA(), p.batterB(), p.runs(), p.balls(), p.unbroken());
                }
            }
            for (MatchAnalytics.OverRuns over : inn.overRuns()) {
                if (!over.complete()) {
                    continue;
                }
                int score = over.runs() + WICKET_WEIGHT * over.wickets();
                if (score > bestScore) {
                    bestScore = score;
                    turning = new TurningPoint(inn.number(), over.over(), over.runs(), over.wickets(), over.bowler());
                }
            }
        }
        var result = card.result();
        return new MatchSummaryFacts(card.matchId(), card.status(), card.teamA(), card.teamB(), card.overs(), card.city(), card.venue(), result == null ? null : result.text(),
            result == null ? null : result.winner(), innings, topBatters, topBowlers, best, turning);
    }
}
