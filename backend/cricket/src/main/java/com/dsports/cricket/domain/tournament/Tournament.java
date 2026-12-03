package com.dsports.cricket.domain.tournament;

import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.BallType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A tournament: who organises it, how it is played and how points are given. Its teams and fixtures are separate (they change on their own); every fixture is an
 * ordinary match. Immutable: a change makes a new value, which the repository saves with the version the caller last saw.
 */
public record Tournament(UUID id, String name, UUID organiserId, String city, LocalDate startsOn, LocalDate endsOn, Format format, int overs, BallType ballType,
                         int ballsPerOver, int playersPerSide, PointsTable.Rules rules, Status status, int version, Instant createdAt, Instant updatedAt) {

    public enum Format { LEAGUE, KNOCKOUT }

    /** DRAFT: teams can still be added and removed. ONGOING: fixtures exist. COMPLETED: finished; nothing changes any more. */
    public enum Status { DRAFT, ONGOING, COMPLETED }

    public static Tournament create(UUID organiserId, String name, String city, LocalDate startsOn, LocalDate endsOn, Format format, int overs, BallType ballType,
                                    Integer ballsPerOver, Integer playersPerSide, PointsTable.Rules rules, Instant now) {
        var tournament = new Tournament(UUID.randomUUID(), clean(name, "The tournament name", 120, true), organiserId, clean(city, "The city", 80, false), startsOn, endsOn,
            format == null ? Format.LEAGUE : format, overs, ballType == null ? BallType.TENNIS : ballType, ballsPerOver == null ? 6 : ballsPerOver,
            playersPerSide == null ? 11 : playersPerSide, rules == null ? PointsTable.Rules.standard() : rules, Status.DRAFT, 0, now, now);
        tournament.validate();
        return tournament;
    }

    /** Name, city and dates can change until the tournament is completed. How it is played (format, overs, points) is fixed once there are fixtures. */
    public Tournament withDetails(String newName, String newCity, LocalDate newStartsOn, LocalDate newEndsOn, Instant now) {
        requireNotCompleted();
        var changed = new Tournament(id, clean(newName, "The tournament name", 120, true), organiserId, clean(newCity, "The city", 80, false), newStartsOn, newEndsOn,
            format, overs, ballType, ballsPerOver, playersPerSide, rules, status, version, createdAt, now);
        changed.validate();
        return changed;
    }

    public Tournament withStatus(Status newStatus, Instant now) {
        return new Tournament(id, name, organiserId, city, startsOn, endsOn, format, overs, ballType, ballsPerOver, playersPerSide, rules, newStatus, version, createdAt, now);
    }

    public Tournament withVersion(int newVersion) {
        return new Tournament(id, name, organiserId, city, startsOn, endsOn, format, overs, ballType, ballsPerOver, playersPerSide, rules, status, newVersion, createdAt, updatedAt);
    }

    public boolean isOrganiser(UUID user) {
        return organiserId.equals(user);
    }

    public void requireDraft() {
        if (status != Status.DRAFT) {
            throw new CricketDomainException(CricketErrorCode.TOURNAMENT_STARTED, "Teams can only be changed before the fixtures are made.");
        }
    }

    public void requireNotCompleted() {
        if (status == Status.COMPLETED) {
            throw new CricketDomainException(CricketErrorCode.TOURNAMENT_STARTED, "This tournament is finished and can no longer be changed.");
        }
    }

    private void validate() {
        require(overs >= 1 && overs <= 100, "Overs must be between 1 and 100");
        require(ballsPerOver >= 4 && ballsPerOver <= 10, "Balls per over must be between 4 and 10");
        require(playersPerSide >= 2 && playersPerSide <= 11, "Players per side must be between 2 and 11");
        require(rules.win() >= 0 && rules.win() <= 10 && rules.tie() >= 0 && rules.tie() <= 10 && rules.noResult() >= 0 && rules.noResult() <= 10, "Points must be between 0 and 10");
        require(startsOn == null || endsOn == null || !endsOn.isBefore(startsOn), "The end date cannot be before the start date");
    }

    private static String clean(String value, String what, int max, boolean required) {
        var text = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            if (required) {
                throw new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, what + " is required");
            }
            return null;
        }
        if (text.length() > max) {
            throw new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, what + " can have at most " + max + " characters");
        }
        return text;
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, message);
        }
    }
}
