package com.dsports.cricket.application.usecase;

import com.dsports.cricket.application.port.MatchRepository;
import com.dsports.cricket.application.port.ScorerInviteRepository;
import com.dsports.cricket.application.port.ScorerInviteRepository.Action;
import com.dsports.cricket.application.port.ScorerInviteRepository.Invite;
import com.dsports.cricket.application.port.TeamRepository;
import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import com.dsports.cricket.domain.model.Match;
import com.dsports.cricket.domain.model.MatchStatus;
import com.dsports.shared.application.TransactionRunner;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Scorer invite links. The creator of a match (for a tournament fixture, the organiser) makes a link and shares it; whoever opens it while signed in becomes a scorer of that match.
 * <ul>
 *   <li><b>Single use:</b> redeeming is one conditional update, so two people opening the link at the same moment cannot both get in.</li>
 *   <li><b>Expiring:</b> 48 hours by default (configuration); an expired link is refused.</li>
 *   <li><b>Revocable:</b> the creator can cancel a link that has not been used.</li>
 *   <li><b>Secret:</b> 256 random bits shown once, never stored (only its SHA-256 hash), never logged and never in an audit record.</li>
 *   <li><b>Audited:</b> created, redeemed, revoked and refused attempts are recorded with who and when.</li>
 *   <li>Every refusal gives the same answer ("no longer valid") so a stranger cannot tell a used link from an expired or invented one.</li>
 * </ul>
 */
public class ScorerInviteUseCase {

    static final int MAX_ACTIVE_PER_MATCH = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ScorerInviteRepository invites;
    private final MatchRepository matches;
    private final TeamRepository teams;
    private final TransactionRunner tx;
    private final Clock clock;
    private final Duration lifetime;

    public ScorerInviteUseCase(ScorerInviteRepository invites, MatchRepository matches, TeamRepository teams, TransactionRunner tx, Clock clock, Duration lifetime) {
        this.invites = invites;
        this.matches = matches;
        this.teams = teams;
        this.tx = tx;
        this.clock = clock;
        this.lifetime = lifetime;
    }

    /** The secret {@code token} is in this result and nowhere else, once. */
    public record Created(UUID id, UUID matchId, String token, Instant expiresAt) {
    }

    public record InviteView(UUID id, String status, Instant createdAt, Instant expiresAt, Instant usedAt) {
    }

    public record Redeemed(UUID matchId, String teamA, String teamB) {
    }

    public Mono<Created> create(Actor actor, UUID matchId) {
        return creatorOf(actor, matchId).flatMap(match -> {
            if (finished(match)) {
                return Mono.<Created>error(new CricketDomainException(CricketErrorCode.MATCH_LOCKED, "This match is finished, so it needs no new scorer."));
            }
            var now = clock.instant();
            return invites.countActive(matchId, now).flatMap(active -> {
                if (active >= MAX_ACTIVE_PER_MATCH) {
                    return Mono.<Created>error(new CricketDomainException(CricketErrorCode.VALIDATION_ERROR,
                        "There are already " + MAX_ACTIVE_PER_MATCH + " invite links waiting to be used for this match. Revoke one first."));
                }
                var token = newToken();
                var invite = new Invite(UUID.randomUUID(), matchId, actor.id(), now, now.plus(lifetime), ScorerInviteRepository.Status.ACTIVE, null, null, null);
                return tx.inTransaction(() -> invites.create(invite, hash(token)).then(invites.audit(invite.id(), matchId, Action.CREATED, actor.id(), now, null)))
                    .thenReturn(new Created(invite.id(), matchId, token, invite.expiresAt()));
            });
        });
    }

    public Flux<InviteView> list(Actor actor, UUID matchId) {
        var now = clock.instant();
        return creatorOf(actor, matchId).flatMapMany(m -> invites.findByMatch(matchId)).map(i -> new InviteView(i.id(), i.effectiveStatus(now), i.createdAt(), i.expiresAt(), i.usedAt()));
    }

    public Mono<InviteView> revoke(Actor actor, UUID matchId, UUID inviteId) {
        return creatorOf(actor, matchId).flatMap(m -> invites.findById(inviteId).filter(i -> i.matchId().equals(matchId))
            .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.INVITE_NOT_FOUND, "Invite not found")))
            .flatMap(i -> {
                var now = clock.instant();
                return tx.inTransaction(() -> invites.markRevoked(inviteId, now).flatMap(revoked -> revoked
                    ? invites.audit(inviteId, matchId, Action.REVOKED, actor.id(), now, null).thenReturn(true) : Mono.just(false)))
                    .flatMap(revoked -> revoked ? invites.findById(inviteId)
                        : Mono.<Invite>error(new CricketDomainException(CricketErrorCode.INVITE_INVALID, "That link was already used or revoked.")));
            })).map(i -> new InviteView(i.id(), i.effectiveStatus(clock.instant()), i.createdAt(), i.expiresAt(), i.usedAt()));
    }

    public Flux<ScorerInviteRepository.AuditEntry> audit(Actor actor, UUID matchId) {
        return creatorOf(actor, matchId).flatMapMany(m -> invites.auditOf(matchId, 100));
    }

    /** The signed-in person opens the link. Any problem is the same "no longer valid" answer; the attempt is recorded when the link is known. */
    public Mono<Redeemed> redeem(Actor actor, String token) {
        if (token == null || token.length() < 20 || token.length() > 100) {
            return Mono.error(invalid());
        }
        var now = clock.instant();
        return invites.findByHash(hash(token.strip())).switchIfEmpty(Mono.error(invalid())).flatMap(invite -> {
            if (invite.status() != ScorerInviteRepository.Status.ACTIVE || !invite.expiresAt().isAfter(now)) {
                return refuse(invite, actor, invite.status() == ScorerInviteRepository.Status.ACTIVE ? "expired" : invite.status().name().toLowerCase());
            }
            return matches.findById(invite.matchId()).switchIfEmpty(Mono.error(invalid())).flatMap(match -> {
                if (finished(match)) {
                    return refuse(invite, actor, "match finished");
                }
                if (match.isScorer(actor.id())) {
                    // Already allowed to score: nothing to give, and the link is not spent on someone who does not need it.
                    return Mono.<Redeemed>error(new CricketDomainException(CricketErrorCode.SCORER_ALREADY_ADDED, "You can already score this match."));
                }
                return tx.inTransaction(() -> invites.markUsed(invite.id(), actor.id(), now).flatMap(won -> {
                    if (!won) {
                        return Mono.<Match>error(invalid());          // someone else used it a moment ago, or it was revoked
                    }
                    match.addScorer(actor.id(), now);
                    return matches.save(match).flatMap(saved -> invites.audit(invite.id(), saved.getId(), Action.REDEEMED, actor.id(), now, null).thenReturn(saved));
                })).onErrorResume(CricketDomainException.class, e -> e.getErrorCode() == CricketErrorCode.INVITE_INVALID
                        ? invites.audit(invite.id(), invite.matchId(), Action.REFUSED, actor.id(), now, "used or revoked meanwhile").then(Mono.<Match>error(e))
                        : Mono.<Match>error(e))
                    .flatMap(saved -> Mono.zip(teams.findById(saved.getTeamAId()), teams.findById(saved.getTeamBId()))
                        .map(pair -> new Redeemed(saved.getId(), pair.getT1().getName(), pair.getT2().getName())));
            });
        });
    }

    // ---- helpers ----

    private Mono<Redeemed> refuse(Invite invite, Actor actor, String why) {
        return invites.audit(invite.id(), invite.matchId(), Action.REFUSED, actor.id(), clock.instant(), why).then(Mono.<Redeemed>error(invalid()));
    }

    private Mono<Match> creatorOf(Actor actor, UUID matchId) {
        return matches.findById(matchId)
            .switchIfEmpty(Mono.error(new CricketDomainException(CricketErrorCode.MATCH_NOT_FOUND, "Match not found: " + matchId)))
            .flatMap(match -> {
                if (match.getCreatedBy().equals(actor.id())) {
                    return Mono.just(match);
                }
                // Someone who cannot even see the match learns nothing; a scorer who can see it is told they may not.
                return match.isScorer(actor.id())
                    ? Mono.<Match>error(new CricketDomainException(CricketErrorCode.NOT_ALLOWED, "Only the match's creator can do that"))
                    : Mono.<Match>error(new CricketDomainException(CricketErrorCode.MATCH_NOT_FOUND, "Match not found: " + matchId));
            });
    }

    private static boolean finished(Match match) {
        var s = match.getStatus();
        return s == MatchStatus.COMPLETED || s == MatchStatus.ABANDONED || s == MatchStatus.NO_RESULT;
    }

    private static CricketDomainException invalid() {
        return new CricketDomainException(CricketErrorCode.INVITE_INVALID, "This invite link is no longer valid. Ask for a new one.");
    }

    static String newToken() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
