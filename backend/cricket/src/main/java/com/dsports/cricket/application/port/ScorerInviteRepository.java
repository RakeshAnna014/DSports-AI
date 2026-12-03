package com.dsports.cricket.application.port;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

/** Scorer invites and their audit trail. Only a hash of an invite's secret is ever stored. The audit table is insert-only: there is no way here to change or delete a record. */
public interface ScorerInviteRepository {

    enum Status { ACTIVE, USED, REVOKED }

    record Invite(UUID id, UUID matchId, UUID createdBy, Instant createdAt, Instant expiresAt, Status status, UUID usedBy, Instant usedAt, Instant revokedAt) {
        /** What the person sees: an active invite whose time has passed is EXPIRED. */
        public String effectiveStatus(Instant now) {
            return status == Status.ACTIVE && !expiresAt.isAfter(now) ? "EXPIRED" : status.name();
        }
    }

    enum Action { CREATED, REDEEMED, REVOKED, REFUSED }

    record AuditEntry(long id, UUID inviteId, UUID matchId, Action action, UUID actorId, Instant occurredAt, String detail) {
    }

    Mono<Void> create(Invite invite, String tokenHash);

    Mono<Invite> findByHash(String tokenHash);

    Mono<Invite> findById(UUID inviteId);

    Flux<Invite> findByMatch(UUID matchId);

    /** Counts invites that can still be used right now. */
    Mono<Long> countActive(UUID matchId, Instant now);

    /**
     * Marks the invite used by this user, but only if it is still ACTIVE and not expired: one statement, so two people opening the same link at the same time cannot both succeed.
     * {@code true} when this call used it.
     */
    Mono<Boolean> markUsed(UUID inviteId, UUID user, Instant now);

    /** {@code true} when this call revoked an ACTIVE invite. */
    Mono<Boolean> markRevoked(UUID inviteId, Instant now);

    Mono<Void> audit(UUID inviteId, UUID matchId, Action action, UUID actor, Instant at, String detail);

    Flux<AuditEntry> auditOf(UUID matchId, int limit);
}
