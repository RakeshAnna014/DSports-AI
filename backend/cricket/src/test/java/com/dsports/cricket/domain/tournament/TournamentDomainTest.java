package com.dsports.cricket.domain.tournament;

import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.BallType;
import com.dsports.cricket.domain.model.MatchStatus;
import com.dsports.cricket.domain.scoring.GoldenMatch;
import com.dsports.cricket.domain.scoring.MatchScoring;
import com.dsports.cricket.domain.tournament.Leaderboards.AwardWeights;
import com.dsports.cricket.domain.tournament.Leaderboards.Qualifiers;
import com.dsports.cricket.domain.tournament.Leaderboards.Stat;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TournamentDomainTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final UUID ORGANISER = new UUID(9, 9);

    private static UUID t(int n) {
        return new UUID(0, n);
    }

    private static Tournament tournament() {
        return Tournament.create(ORGANISER, "  Summer   Cup ", " Pune ", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 20), Tournament.Format.LEAGUE, 10, BallType.TENNIS, null, null, null, NOW);
    }

    // ---- the tournament itself ----

    @Test
    void aTournamentIsCreatedAsADraftWithCleanedTextAndTheStandardPoints() {
        var t = tournament();
        assertThat(t.name()).isEqualTo("Summer Cup");
        assertThat(t.city()).isEqualTo("Pune");
        assertThat(t.status()).isEqualTo(Tournament.Status.DRAFT);
        assertThat(t.rules()).isEqualTo(PointsTable.Rules.standard());
        assertThat(t.ballsPerOver()).isEqualTo(6);
        assertThat(t.playersPerSide()).isEqualTo(11);
        assertThat(t.version()).isZero();
        assertThat(t.isOrganiser(ORGANISER)).isTrue();
        assertThat(t.isOrganiser(UUID.randomUUID())).isFalse();
    }

    @Test
    void badValuesAreRefusedWithAMessage() {
        for (Runnable bad : List.<Runnable>of(
            () -> Tournament.create(ORGANISER, " ", null, null, null, null, 10, null, null, null, null, NOW),
            () -> Tournament.create(ORGANISER, "x".repeat(121), null, null, null, null, 10, null, null, null, null, NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, null, null, null, 0, null, null, null, null, NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, null, null, null, 101, null, null, null, null, NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, null, null, null, 10, null, 3, null, null, NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, null, null, null, 10, null, null, 1, null, NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, null, null, null, 10, null, null, null, new PointsTable.Rules(11, 1, 1), NOW),
            () -> Tournament.create(ORGANISER, "Cup", null, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 10), null, 10, null, null, null, null, NOW))) {
            assertThatThrownBy(bad::run).isInstanceOf(CricketDomainException.class).extracting(e -> ((CricketDomainException) e).getErrorCode()).isEqualTo(CricketErrorCode.VALIDATION_ERROR);
        }
    }

    @Test
    void detailsChangeUntilItIsCompletedAndTeamsOnlyWhileItIsADraft() {
        var t = tournament();
        var changed = t.withDetails("Winter Cup", null, null, null, NOW.plusSeconds(5));
        assertThat(changed.name()).isEqualTo("Winter Cup");
        assertThat(changed.city()).isNull();
        t.requireDraft();
        var ongoing = t.withStatus(Tournament.Status.ONGOING, NOW);
        assertThatThrownBy(ongoing::requireDraft).extracting(e -> ((CricketDomainException) e).getErrorCode()).isEqualTo(CricketErrorCode.TOURNAMENT_STARTED);
        ongoing.withDetails("Still editable", null, null, null, NOW);
        var done = t.withStatus(Tournament.Status.COMPLETED, NOW);
        assertThatThrownBy(() -> done.withDetails("No", null, null, null, NOW)).isInstanceOf(CricketDomainException.class);
    }

    // ---- knockout rounds ----

    @Test
    void laterKnockoutRoundsPairTheWinnersInOrder() {
        assertThat(Bracket.nextRound(2, List.of(t(1), t(2), t(3), t(4)))).containsExactly(new Fixtures.Pairing(2, 0, t(1), t(2)), new Fixtures.Pairing(2, 1, t(3), t(4)));
        assertThat(Bracket.nextRound(3, List.of(t(7), t(5)))).containsExactly(new Fixtures.Pairing(3, 0, t(7), t(5)));
        assertThat(Bracket.nextRound(2, List.of(t(1)))).isEmpty();
        assertThat(Bracket.isFinished(List.of(t(1)))).isTrue();
        assertThat(Bracket.isFinished(List.of(t(1), t(2)))).isFalse();
        assertThatThrownBy(() -> Bracket.nextRound(2, List.of(t(1), t(2), t(3)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aWholeEightTeamKnockoutReachesOneChampion() {
        var teams = IntStream8();
        var round = Fixtures.knockoutFirstRound(teams);
        assertThat(round).hasSize(4);
        var winners = round.stream().map(Fixtures.Pairing::a).toList();                  // the higher seed always wins
        int roundNumber = 1;
        while (!Bracket.isFinished(winners)) {
            roundNumber++;
            var next = Bracket.nextRound(roundNumber, winners);
            assertThat(next).hasSize(winners.size() / 2);
            winners = next.stream().map(Fixtures.Pairing::a).toList();
        }
        assertThat(roundNumber).isEqualTo(3);
        assertThat(winners).containsExactly(t(1));
    }

    private static List<UUID> IntStream8() {
        return java.util.stream.IntStream.rangeClosed(1, 8).mapToObj(TournamentDomainTest::t).toList();
    }

    // ---- how a finished match counts ----

    private static final com.dsports.cricket.domain.scoring.MatchScore GOLDEN = MatchScoring.fold(GoldenMatch.SETUP, GoldenMatch.wholeMatch());

    @Test
    void aCompletedMatchCountsAsAResultWithTheRunsAndBallsOfBothInnings() {
        var played = Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.COMPLETED, GOLDEN, 6).orElseThrow();
        assertThat(played.outcome()).isEqualTo(PointsTable.Outcome.RESULT);
        assertThat(played.winner()).isEqualTo(GoldenMatch.TIGERS);                         // Tigers chase 23 and win off the last ball
        assertThat(played.first().team()).isEqualTo(GoldenMatch.LIONS);
        assertThat(played.first().runs()).isEqualTo(22);
        assertThat(played.first().quotaBalls()).isEqualTo(12);                             // two overs of six
        assertThat(played.second().runs()).isGreaterThanOrEqualTo(23);
        assertThat(played.first().allOut()).isFalse();
    }

    @Test
    void aMatchThatIsNotFinishedCountsForNothingAndAnAbandonedOneIsNoResult() {
        assertThat(Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.IN_PROGRESS, GOLDEN, 6)).isEmpty();
        assertThat(Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.SCHEDULED, null, 6)).isEmpty();
        var abandoned = Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.ABANDONED, null, 6).orElseThrow();
        assertThat(abandoned.outcome()).isEqualTo(PointsTable.Outcome.NO_RESULT);
        assertThat(abandoned.winner()).isNull();
        assertThat(abandoned.first()).isNull();
        assertThat(Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.NO_RESULT, null, 6)).isPresent();
    }

    @Test
    void theTableIsBuiltFromTheMappedResultAndPutsTheWinnerFirst() {
        var played = Standings.played(GoldenMatch.LIONS, GoldenMatch.TIGERS, MatchStatus.COMPLETED, GOLDEN, 6).orElseThrow();
        var table = PointsTable.compute(List.of(GoldenMatch.LIONS, GoldenMatch.TIGERS), List.of(played), PointsTable.Rules.standard(), 6);
        assertThat(table.get(0).team()).isEqualTo(GoldenMatch.TIGERS);
        assertThat(table.get(0).points()).isEqualTo(2);
        assertThat(table.get(1).points()).isZero();
        assertThat(table.get(0).netRunRate().signum()).isPositive();
    }

    @Test
    void aKnockoutWinnerIsTheMatchWinnerOrElseWhoeverTheOrganiserDecided() {
        assertThat(Standings.winner(MatchStatus.COMPLETED, GOLDEN, null)).contains(GoldenMatch.TIGERS);
        assertThat(Standings.winner(MatchStatus.COMPLETED, GOLDEN, GoldenMatch.LIONS)).contains(GoldenMatch.TIGERS);   // a real result cannot be overridden
        assertThat(Standings.winner(MatchStatus.ABANDONED, null, GoldenMatch.LIONS)).contains(GoldenMatch.LIONS);
        assertThat(Standings.winner(MatchStatus.ABANDONED, null, null)).isEmpty();
        assertThat(Standings.winner(MatchStatus.IN_PROGRESS, GOLDEN, GoldenMatch.LIONS)).isEmpty();
        assertThat(Standings.winner(MatchStatus.SCHEDULED, null, null)).isEmpty();
    }

    // ---- leaderboards and awards ----

    private static Stat stat(UUID match, int player, String name, int runs, int balls, int fours, int sixes, int ballsBowled, int conceded, int wickets) {
        return new Stat(match, t(player), name, runs, balls, fours, sixes, ballsBowled, conceded, wickets, 0, 0, 0, 0);
    }

    private static final UUID M1 = new UUID(5, 1);
    private static final UUID M2 = new UUID(5, 2);
    private static final Qualifiers Q = new Qualifiers(30, 24, 5, 6);

    @Test
    void totalsAreAddedAcrossMatchesAndRankedWithTiesSharingARank() {
        var rows = List.of(
            stat(M1, 1, "Asha", 40, 30, 4, 2, 0, 0, 0), stat(M2, 1, "Asha", 20, 15, 2, 0, 0, 0, 0),
            stat(M1, 2, "Ben", 60, 45, 6, 3, 0, 0, 0),
            stat(M1, 3, "Chen", 60, 40, 5, 4, 24, 30, 3), stat(M2, 4, "Dev", 0, 0, 0, 0, 12, 10, 3));
        var boards = Leaderboards.boards(rows, Q);
        assertThat(boards.mostRuns()).extracting(Leaderboards.Entry::name).containsExactly("Chen", "Asha", "Ben");     // all three have 60: fewer balls first, then the name
        assertThat(boards.mostRuns()).extracting(Leaderboards.Entry::rank).containsExactly(1, 1, 1);
        assertThat(boards.mostRuns().get(1).value()).isEqualByComparingTo("60");                                         // Asha 40 + 20
        assertThat(boards.mostWickets()).extracting(Leaderboards.Entry::name).containsExactly("Dev", "Chen");          // equal wickets: fewer runs conceded first
        assertThat(boards.mostSixes()).extracting(Leaderboards.Entry::name).containsExactly("Chen", "Ben", "Asha");
    }

    @Test
    void strikeRateAndEconomyNeedEnoughBallsSoAOneBallHeroDoesNotWin() {
        var rows = List.of(
            stat(M1, 1, "OneBall", 6, 1, 0, 1, 1, 0, 1),
            stat(M1, 2, "Steady", 60, 40, 5, 1, 30, 40, 1),
            stat(M1, 3, "Quick", 45, 25, 2, 3, 24, 60, 0));
        var boards = Leaderboards.boards(rows, Q);
        assertThat(boards.bestStrikeRate()).extracting(Leaderboards.Entry::name).containsExactly("Steady");              // only Steady reached 30 balls
        assertThat(boards.bestStrikeRate().get(0).value()).isEqualByComparingTo("150.00");
        assertThat(boards.bestEconomy()).extracting(Leaderboards.Entry::name).containsExactly("Steady", "Quick");        // 8.00 then 15.00 runs an over
        assertThat(boards.bestEconomy().get(0).value()).isEqualByComparingTo("8.00");
    }

    @Test
    void emptyDataGivesEmptyBoardsAndTheTopListIsCapped() {
        var empty = Leaderboards.boards(List.of(), Q);
        assertThat(empty.mostRuns()).isEmpty();
        assertThat(empty.bestEconomy()).isEmpty();
        var many = java.util.stream.IntStream.rangeClosed(1, 12).mapToObj(i -> stat(M1, i, "P" + i, i, 5, 0, 0, 0, 0, 0)).toList();
        assertThat(Leaderboards.boards(many, Q).mostRuns()).hasSize(5);
    }

    @Test
    void thePlayerOfTheMatchIsChosenByTheWrittenPointsAndTheReasonIsReturned() {
        var weights = AwardWeights.standard();
        var rows = List.of(
            new Stat(M1, t(1), "Batter", 50, 30, 4, 2, 0, 0, 0, 0, 0, 0, 0),           // 50 + 4 + 4 = 58
            new Stat(M1, t(2), "Bowler", 5, 6, 0, 0, 24, 20, 3, 1, 1, 0, 0),            // 5 + 75 + 8 + 10 = 98
            new Stat(M1, t(3), "Quiet", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        var award = Leaderboards.playerOfTheMatch(rows, weights).orElseThrow();
        assertThat(award.name()).isEqualTo("Bowler");
        assertThat(award.points()).isEqualTo(98);
        assertThat(award.breakdown()).containsEntry("wickets", 75).containsEntry("maidens", 8).containsEntry("catches", 10).containsEntry("runs", 5);
        assertThat(award.breakdown().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(award.points());
        assertThat(award.matchId()).isEqualTo(M1);
        assertThat(Leaderboards.playerOfTheMatch(List.of(rows.get(2)), weights)).isEmpty();
        assertThat(Leaderboards.playerOfTheMatch(List.of(), weights)).isEmpty();
    }

    @Test
    void equalAwardPointsAreBrokenByRunsThenWicketsThenAFixedIdOrder() {
        var weights = new AwardWeights(1, 0, 0, 1, 0, 0, 0, 0);
        var moreRuns = new Stat(M1, t(8), "Runs", 10, 10, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        var moreWickets = new Stat(M1, t(9), "Wickets", 0, 0, 0, 0, 6, 1, 10, 0, 0, 0, 0);
        assertThat(Leaderboards.playerOfTheMatch(List.of(moreWickets, moreRuns), weights).orElseThrow().name()).isEqualTo("Runs");
        var twinA = new Stat(M1, t(1), "A", 10, 10, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        var twinB = new Stat(M1, t(2), "B", 10, 10, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        assertThat(Leaderboards.playerOfTheMatch(List.of(twinB, twinA), weights).orElseThrow().name()).isEqualTo("A");
        assertThat(Leaderboards.playerOfTheMatch(List.of(twinA, twinB), weights).orElseThrow().name()).isEqualTo("A");
    }

    @Test
    void thePlayerOfTheTournamentAddsUpEveryMatch() {
        var weights = AwardWeights.standard();
        var rows = List.of(
            new Stat(M1, t(1), "Steady", 40, 30, 0, 0, 0, 0, 0, 0, 0, 0, 0), new Stat(M2, t(1), "Steady", 40, 30, 0, 0, 0, 0, 0, 0, 0, 0, 0),      // 80 over two matches
            new Stat(M1, t(2), "Flash", 70, 40, 0, 0, 0, 0, 0, 0, 0, 0, 0));                                                                       // 70 in one
        var award = Leaderboards.playerOfTheTournament(rows, weights).orElseThrow();
        assertThat(award.name()).isEqualTo("Steady");
        assertThat(award.points()).isEqualTo(80);
        assertThat(award.matchId()).isNull();
    }
}
