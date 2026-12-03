package com.dsports.cricket.domain.tournament;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The later rounds of a knockout, worked out from the winners of the round before. The first round (with byes for a bracket that is not full) is made by
 * {@link Fixtures#knockoutFirstRound}; since a bye counts as an automatic win, every round after it has a power-of-two number of winners and so pairs up exactly.
 * Pure code: the same winners in the same order always give the same pairings.
 */
public final class Bracket {

    private Bracket() {
    }

    /** One winner left means the tournament has a champion and there is nothing more to play. */
    public static boolean isFinished(List<UUID> winners) {
        return winners.size() == 1;
    }

    /** The winners are in the order of the fixtures they won; the first plays the second, the third plays the fourth, and so on. */
    public static List<Fixtures.Pairing> nextRound(int round, List<UUID> winners) {
        if (winners.size() < 2) {
            return List.of();
        }
        if (Integer.bitCount(winners.size()) != 1) {
            throw new IllegalArgumentException("A knockout round must have a power-of-two number of winners, not " + winners.size());
        }
        var pairings = new ArrayList<Fixtures.Pairing>();
        for (int i = 0; i + 1 < winners.size(); i += 2) {
            pairings.add(new Fixtures.Pairing(round, i / 2, winners.get(i), winners.get(i + 1)));
        }
        return pairings;
    }
}
