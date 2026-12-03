package com.dsports.cricket.domain.tournament;

import com.dsports.cricket.domain.model.MatchStatus;
import com.dsports.cricket.domain.rules.InningsState;
import com.dsports.cricket.domain.rules.MatchResultCalculator;
import com.dsports.cricket.domain.scoring.MatchScore;

import java.util.Optional;
import java.util.UUID;

/**
 * How a finished match counts in the points table. The result is worked out from the scored innings every time (never stored), so an undo inside the correction window
 * changes the table, and once the match is locked after 24 hours nothing can change it. A match that is not finished yet counts for nothing.
 */
public final class Standings {

    private Standings() {
    }

    public static Optional<PointsTable.Played> played(UUID teamA, UUID teamB, MatchStatus status, MatchScore score, int ballsPerOver) {
        if (status == MatchStatus.ABANDONED || status == MatchStatus.NO_RESULT) {
            return Optional.of(new PointsTable.Played(teamA, teamB, PointsTable.Outcome.NO_RESULT, null, null, null));
        }
        if (status != MatchStatus.COMPLETED || score == null || score.innings().size() < 2) {
            return Optional.empty();
        }
        var first = score.innings().get(0);
        var second = score.innings().get(1);
        var result = MatchResultCalculator.compute(first, second);
        if (result.type() == MatchResultCalculator.Type.IN_PROGRESS) {
            return Optional.empty();
        }
        var tie = result.type() == MatchResultCalculator.Type.TIE;
        return Optional.of(new PointsTable.Played(teamA, teamB, tie ? PointsTable.Outcome.TIE : PointsTable.Outcome.RESULT, tie ? null : result.winnerTeamId(),
            side(first, ballsPerOver), side(second, ballsPerOver)));
    }

    /**
     * Who goes through in a knockout: the winner of a finished match, or else the winner the organiser decided for a tie or a match with no result.
     * Empty while the fixture is still undecided.
     */
    public static Optional<UUID> winner(MatchStatus status, MatchScore score, UUID decidedWinner) {
        if (status == MatchStatus.COMPLETED && score != null && score.innings().size() >= 2) {
            var result = MatchResultCalculator.compute(score.innings().get(0), score.innings().get(1));
            if (result.type() == MatchResultCalculator.Type.WON_BY_RUNS || result.type() == MatchResultCalculator.Type.WON_BY_WICKETS) {
                return Optional.of(result.winnerTeamId());
            }
        }
        boolean finishedWithoutWinner = status == MatchStatus.ABANDONED || status == MatchStatus.NO_RESULT || status == MatchStatus.COMPLETED;
        return finishedWithoutWinner ? Optional.ofNullable(decidedWinner) : Optional.empty();
    }

    /** The side as it counts for run rate: all out means the whole quota of balls it was entitled to (its own overs, so a shortened chase uses its shortened overs). */
    static PointsTable.Side side(InningsState innings, int ballsPerOver) {
        boolean allOut = innings.endReason() == InningsState.EndReason.ALL_OUT || innings.endReason() == InningsState.EndReason.NO_BATTERS_LEFT;
        return new PointsTable.Side(innings.battingTeamId(), innings.runs(), innings.legalBalls(), allOut, innings.overs() * ballsPerOver);
    }
}
