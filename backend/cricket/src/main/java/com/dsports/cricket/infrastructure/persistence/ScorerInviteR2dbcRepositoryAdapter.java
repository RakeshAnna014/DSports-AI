package com.dsports.cricket.infrastructure.persistence;

import com.dsports.cricket.application.port.ScorerInviteRepository;
import io.r2dbc.spi.Row;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.UUID;

public class ScorerInviteR2dbcRepositoryAdapter implements ScorerInviteRepository {

    private static final String COLUMNS = "id, match_id, created_by, created_at, expires_at, status, used_by, used_at, revoked_at";

    private final DatabaseClient db;

    public ScorerInviteR2dbcRepositoryAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Void> create(Invite i, String tokenHash) {
        return db.sql("INSERT INTO scorer_invites (id, match_id, token_hash, created_by, created_at, expires_at, status) VALUES (:id, :m, :h, :by, :at, :exp, 'ACTIVE')")
            .bind("id", i.id()).bind("m", i.matchId()).bind("h", tokenHash).bind("by", i.createdBy()).bind("at", i.createdAt()).bind("exp", i.expiresAt()).fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Invite> findByHash(String tokenHash) {
        return db.sql("SELECT " + COLUMNS + " FROM scorer_invites WHERE token_hash = :h").bind("h", tokenHash).map((r, m) -> invite(r)).one();
    }

    @Override
    public Mono<Invite> findById(UUID inviteId) {
        return db.sql("SELECT " + COLUMNS + " FROM scorer_invites WHERE id = :id").bind("id", inviteId).map((r, m) -> invite(r)).one();
    }

    @Override
    public Flux<Invite> findByMatch(UUID matchId) {
        return db.sql("SELECT " + COLUMNS + " FROM scorer_invites WHERE match_id = :m ORDER BY created_at DESC LIMIT 50").bind("m", matchId).map((r, m) -> invite(r)).all();
    }

    @Override
    public Mono<Long> countActive(UUID matchId, Instant now) {
        return db.sql("SELECT count(*) AS n FROM scorer_invites WHERE match_id = :m AND status = 'ACTIVE' AND expires_at > :now").bind("m", matchId).bind("now", now)
            .map((r, m) -> r.get("n", Long.class)).one();
    }

    @Override
    public Mono<Boolean> markUsed(UUID inviteId, UUID user, Instant now) {
        return db.sql("UPDATE scorer_invites SET status = 'USED', used_by = :u, used_at = :now WHERE id = :id AND status = 'ACTIVE' AND expires_at > :now")
            .bind("u", user).bind("now", now).bind("id", inviteId).fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Boolean> markRevoked(UUID inviteId, Instant now) {
        return db.sql("UPDATE scorer_invites SET status = 'REVOKED', revoked_at = :now WHERE id = :id AND status = 'ACTIVE'").bind("now", now).bind("id", inviteId).fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Void> audit(UUID inviteId, UUID matchId, Action action, UUID actor, Instant at, String detail) {
        var spec = db.sql("INSERT INTO scorer_invite_audit (invite_id, match_id, action, actor_id, occurred_at, detail) VALUES (:i, :m, :a, :actor, :at, :d)")
            .bind("i", inviteId).bind("m", matchId).bind("a", action.name()).bind("at", at);
        spec = actor == null ? spec.bindNull("actor", UUID.class) : spec.bind("actor", actor);
        spec = detail == null ? spec.bindNull("d", String.class) : spec.bind("d", detail.length() > 200 ? detail.substring(0, 200) : detail);
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Flux<AuditEntry> auditOf(UUID matchId, int limit) {
        return db.sql("SELECT id, invite_id, match_id, action, actor_id, occurred_at, detail FROM scorer_invite_audit WHERE match_id = :m ORDER BY occurred_at DESC, id DESC LIMIT :l")
            .bind("m", matchId).bind("l", Math.max(1, Math.min(limit, 200)))
            .map((r, m) -> new AuditEntry(r.get("id", Long.class), r.get("invite_id", UUID.class), r.get("match_id", UUID.class), Action.valueOf(r.get("action", String.class)),
                r.get("actor_id", UUID.class), r.get("occurred_at", Instant.class), r.get("detail", String.class))).all();
    }

    private static Invite invite(Row r) {
        return new Invite(r.get("id", UUID.class), r.get("match_id", UUID.class), r.get("created_by", UUID.class), r.get("created_at", Instant.class), r.get("expires_at", Instant.class),
            Status.valueOf(r.get("status", String.class)), r.get("used_by", UUID.class), r.get("used_at", Instant.class), r.get("revoked_at", Instant.class));
    }
}
