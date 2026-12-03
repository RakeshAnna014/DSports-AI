package com.dsports.cricket.application.result;

import com.dsports.cricket.domain.tournament.Leaderboards;
import com.dsports.cricket.domain.tournament.Tournament;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the tournament routes return. Names come from the teams and players; nothing private (no phone numbers, no emails). */
public final class TournamentResults {

    private TournamentResults() {
    }

    public record TeamRef(UUID id, String name) {
    }

    public record TeamEntry(UUID teamId, String name, int seed) {
    }

    public record Points(int win, int tie, int noResult) {
    }

    /** A tournament with its teams. {@code organiser} is true only for the signed-in organiser (the screens show the edit controls from it; the server checks again on every change). */
    public record TournamentView(UUID id, String name, String city, LocalDate startsOn, LocalDate endsOn, Tournament.Format format, int overs, String ballType, int ballsPerOver,
                                 int playersPerSide, Points points, Tournament.Status status, int version, boolean organiser, List<TeamEntry> teams, int fixtureCount,
                                 int finishedCount, TeamRef champion, Instant createdAt) {
    }

    public record TournamentSummary(UUID id, String name, String city, LocalDate startsOn, LocalDate endsOn, Tournament.Format format, int overs, Tournament.Status status, int teamCount) {
    }

    /** {@code state}: UPCOMING (not started), LIVE (being played), FINISHED, NEEDS_DECISION (a knockout match ended with no winner), BYE (goes through without playing). */
    public record FixtureView(UUID id, int round, int position, TeamRef teamA, TeamRef teamB, String state, UUID matchId, String summary, TeamRef winner, Instant scheduledAt,
                              String decidedReason) {
    }

    public record TableRow(int position, TeamRef team, int played, int won, int lost, int tied, int noResult, int points, BigDecimal netRunRate) {
    }

    public record StandingsView(List<TableRow> rows, Points points, String note) {
    }

    public record BoardEntry(int rank, UUID playerId, String name, BigDecimal value, int runs, int balls, int wickets, int ballsBowled, int runsConceded, int sixes) {
        public static BoardEntry of(Leaderboards.Entry e) {
            return new BoardEntry(e.rank(), e.playerId(), e.name(), e.value(), e.runs(), e.balls(), e.wickets(), e.ballsBowled(), e.runsConceded(), e.sixes());
        }
    }

    public record LeaderboardsView(List<BoardEntry> mostRuns, List<BoardEntry> mostWickets, List<BoardEntry> mostSixes, List<BoardEntry> bestStrikeRate, List<BoardEntry> bestEconomy,
                                   int minBallsFaced, int minBallsBowled) {
    }

    public record AwardView(UUID playerId, String name, int points, Map<String, Integer> breakdown) {
    }

    public record MatchAwardView(UUID fixtureId, UUID matchId, int round, TeamRef teamA, TeamRef teamB, AwardView playerOfTheMatch) {
    }

    public record AwardsView(AwardView playerOfTheTournament, List<MatchAwardView> playersOfTheMatch, Map<String, Integer> weights) {
    }
}
