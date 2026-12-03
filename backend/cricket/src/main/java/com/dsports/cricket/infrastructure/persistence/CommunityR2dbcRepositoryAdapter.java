package com.dsports.cricket.infrastructure.persistence;

import com.dsports.cricket.application.port.CommunityRepository;
import io.r2dbc.spi.Row;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

public class CommunityR2dbcRepositoryAdapter implements CommunityRepository {

    private static final String POST = "SELECT p.id, p.author_id, p.author_name, p.kind, p.sport, p.city, p.play_date, p.note, p.status, p.created_at, p.expires_at, p.hidden_reason,"
        + " (SELECT count(*) FROM community_responses r WHERE r.post_id = p.id) AS responses,"
        + " (SELECT count(*) FROM community_reports x WHERE x.post_id = p.id) AS reports FROM community_posts p ";

    private final DatabaseClient db;

    public CommunityR2dbcRepositoryAdapter(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Void> insert(Post p) {
        var spec = db.sql("INSERT INTO community_posts (id, author_id, author_name, kind, sport, city, play_date, note, status, created_at, expires_at) "
                + "VALUES (:id, :a, :an, :k, :s, :c, :d, :n, 'ACTIVE', :at, :exp)")
            .bind("id", p.id()).bind("a", p.authorId()).bind("an", p.authorName()).bind("k", p.kind().name()).bind("s", p.sport()).bind("c", p.city())
            .bind("d", p.playDate()).bind("at", p.createdAt()).bind("exp", p.expiresAt());
        spec = p.note() == null ? spec.bindNull("n", String.class) : spec.bind("n", p.note());
        return spec.fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Post> findById(UUID id) {
        return db.sql(POST + "WHERE p.id = :id").bind("id", id).map((r, m) -> post(r)).one();
    }

    @Override
    public Flux<Post> findOpen(PostFilter f, Instant now, int limit) {
        var sql = new StringBuilder(POST + "WHERE p.status = 'ACTIVE' AND p.expires_at > :now");
        if (f.kind() != null) {
            sql.append(" AND p.kind = :k");
        }
        if (f.city() != null) {
            sql.append(" AND lower(p.city) = lower(:c)");
        }
        if (f.sport() != null) {
            sql.append(" AND lower(p.sport) = lower(:s)");
        }
        if (f.date() != null) {
            sql.append(" AND p.play_date = :d");
        }
        sql.append(" ORDER BY p.play_date, p.created_at DESC, p.id LIMIT :l");
        var spec = db.sql(sql.toString()).bind("now", now).bind("l", Math.max(1, Math.min(limit, 100)));
        if (f.kind() != null) {
            spec = spec.bind("k", f.kind().name());
        }
        if (f.city() != null) {
            spec = spec.bind("c", f.city());
        }
        if (f.sport() != null) {
            spec = spec.bind("s", f.sport());
        }
        if (f.date() != null) {
            spec = spec.bind("d", f.date());
        }
        return spec.map((r, m) -> post(r)).all();
    }

    @Override
    public Flux<Post> findByAuthor(UUID authorId, int limit) {
        return db.sql(POST + "WHERE p.author_id = :a ORDER BY p.created_at DESC LIMIT :l").bind("a", authorId).bind("l", limit).map((r, m) -> post(r)).all();
    }

    @Override
    public Mono<Long> countOpenByAuthor(UUID authorId, Instant now) {
        return db.sql("SELECT count(*) AS n FROM community_posts WHERE author_id = :a AND status = 'ACTIVE' AND expires_at > :now").bind("a", authorId).bind("now", now)
            .map((r, m) -> r.get("n", Long.class)).one();
    }

    @Override
    public Mono<Boolean> close(UUID postId, UUID authorId, Instant now) {
        return db.sql("UPDATE community_posts SET status = 'CLOSED', closed_at = :now WHERE id = :id AND author_id = :a AND status = 'ACTIVE'")
            .bind("now", now).bind("id", postId).bind("a", authorId).fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Boolean> addResponse(Response r) {
        var spec = db.sql("INSERT INTO community_responses (post_id, responder_id, responder_name, message, created_at) VALUES (:p, :r, :n, :m, :at) ON CONFLICT DO NOTHING")
            .bind("p", r.postId()).bind("r", r.responderId()).bind("n", r.responderName()).bind("at", r.createdAt());
        spec = r.message() == null ? spec.bindNull("m", String.class) : spec.bind("m", r.message());
        return spec.fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Long> countResponses(UUID postId) {
        return db.sql("SELECT count(*) AS n FROM community_responses WHERE post_id = :p").bind("p", postId).map((r, m) -> r.get("n", Long.class)).one();
    }

    @Override
    public Flux<Response> responsesOf(UUID postId, int limit) {
        return db.sql("SELECT post_id, responder_id, responder_name, message, created_at FROM community_responses WHERE post_id = :p ORDER BY created_at LIMIT :l")
            .bind("p", postId).bind("l", limit)
            .map((r, m) -> new Response(r.get("post_id", UUID.class), r.get("responder_id", UUID.class), r.get("responder_name", String.class), r.get("message", String.class),
                r.get("created_at", Instant.class))).all();
    }

    @Override
    public Mono<Boolean> hasResponded(UUID postId, UUID responderId) {
        return db.sql("SELECT 1 AS x FROM community_responses WHERE post_id = :p AND responder_id = :r").bind("p", postId).bind("r", responderId).map((r, m) -> true).one().defaultIfEmpty(false);
    }

    @Override
    public Mono<Boolean> addReport(UUID postId, Report r) {
        var spec = db.sql("INSERT INTO community_reports (post_id, reporter_id, reason, detail, created_at) VALUES (:p, :r, :re, :d, :at) ON CONFLICT DO NOTHING")
            .bind("p", postId).bind("r", r.reporterId()).bind("re", r.reason().name()).bind("at", r.createdAt());
        spec = r.detail() == null ? spec.bindNull("d", String.class) : spec.bind("d", r.detail());
        return spec.fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Flux<Report> reportsOf(UUID postId) {
        return db.sql("SELECT reporter_id, reason, detail, created_at FROM community_reports WHERE post_id = :p ORDER BY created_at").bind("p", postId)
            .map((r, m) -> new Report(r.get("reporter_id", UUID.class), Reason.valueOf(r.get("reason", String.class)), r.get("detail", String.class), r.get("created_at", Instant.class))).all();
    }

    @Override
    public Mono<Long> countReports(UUID postId) {
        return db.sql("SELECT count(*) AS n FROM community_reports WHERE post_id = :p").bind("p", postId).map((r, m) -> r.get("n", Long.class)).one();
    }

    @Override
    public Flux<Post> reported(int limit) {
        return db.sql(POST + "WHERE EXISTS (SELECT 1 FROM community_reports x WHERE x.post_id = p.id) ORDER BY (p.status = 'HIDDEN'), p.created_at DESC LIMIT :l").bind("l", limit).map((r, m) -> post(r)).all();
    }

    @Override
    public Mono<Boolean> hide(UUID postId, UUID by, String reason, Instant now) {
        var spec = db.sql("UPDATE community_posts SET status = 'HIDDEN', hidden_by = :by, hidden_at = :now, hidden_reason = :r WHERE id = :id AND status <> 'HIDDEN'")
            .bind("now", now).bind("id", postId).bind("r", reason);
        spec = by == null ? spec.bindNull("by", UUID.class) : spec.bind("by", by);
        return spec.fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Boolean> unhide(UUID postId) {
        return db.sql("UPDATE community_posts SET status = 'ACTIVE', hidden_by = NULL, hidden_at = NULL, hidden_reason = NULL WHERE id = :id AND status = 'HIDDEN'")
            .bind("id", postId).fetch().rowsUpdated().map(n -> n == 1);
    }

    // ---- follows ----

    @Override
    public Mono<Boolean> addFollow(UUID follower, TargetType type, UUID target, Instant now) {
        return db.sql("INSERT INTO follows (follower_id, target_type, target_id, created_at) VALUES (:f, :t, :id, :at) ON CONFLICT DO NOTHING")
            .bind("f", follower).bind("t", type.name()).bind("id", target).bind("at", now).fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Boolean> removeFollow(UUID follower, TargetType type, UUID target) {
        return db.sql("DELETE FROM follows WHERE follower_id = :f AND target_type = :t AND target_id = :id").bind("f", follower).bind("t", type.name()).bind("id", target)
            .fetch().rowsUpdated().map(n -> n == 1);
    }

    @Override
    public Mono<Long> countFollows(UUID follower) {
        return db.sql("SELECT count(*) AS n FROM follows WHERE follower_id = :f").bind("f", follower).map((r, m) -> r.get("n", Long.class)).one();
    }

    @Override
    public Flux<Follow> followsOf(UUID follower) {
        return db.sql("SELECT f.target_type, f.target_id, COALESCE(t.name, p.name) AS name FROM follows f LEFT JOIN teams t ON f.target_type = 'TEAM' AND t.id = f.target_id "
                + "LEFT JOIN players p ON f.target_type = 'PLAYER' AND p.id = f.target_id WHERE f.follower_id = :f ORDER BY f.created_at DESC")
            .bind("f", follower).map((r, m) -> new Follow(TargetType.valueOf(r.get("target_type", String.class)), r.get("target_id", UUID.class), r.get("name", String.class))).all();
    }

    @Override
    public Mono<Boolean> teamHasPublicMatch(UUID teamId) {
        return db.sql("SELECT 1 AS x FROM matches WHERE (team_a_id = :t OR team_b_id = :t) AND status NOT IN ('SCHEDULED', 'TOSS_DONE') LIMIT 1").bind("t", teamId).map((r, m) -> true).one().defaultIfEmpty(false);
    }

    @Override
    public Mono<Boolean> playerIsPublic(UUID playerId) {
        return db.sql("SELECT 1 AS x FROM players WHERE id = :p AND customer_id IS NOT NULL AND public_profile").bind("p", playerId).map((r, m) -> true).one().defaultIfEmpty(false);
    }

    @Override
    public Flux<UUID> teamsOfPlayers(Collection<UUID> playerIds) {
        if (playerIds.isEmpty()) {
            return Flux.empty();
        }
        return db.sql("SELECT DISTINCT team_id FROM team_members WHERE player_id = ANY(:ids)").bind("ids", playerIds.toArray(UUID[]::new)).map((r, m) -> r.get("team_id", UUID.class)).all();
    }

    @Override
    public Flux<Post> openPostsOfPlayers(Collection<UUID> playerIds, Instant now, int limit) {
        if (playerIds.isEmpty()) {
            return Flux.empty();
        }
        return db.sql(POST + "WHERE p.status = 'ACTIVE' AND p.expires_at > :now AND p.author_id IN (SELECT customer_id FROM players WHERE id = ANY(:ids) AND customer_id IS NOT NULL AND public_profile) "
                + "ORDER BY p.created_at DESC LIMIT :l")
            .bind("now", now).bind("ids", playerIds.toArray(UUID[]::new)).bind("l", limit).map((r, m) -> post(r)).all();
    }

    private static Post post(Row r) {
        return new Post(r.get("id", UUID.class), r.get("author_id", UUID.class), r.get("author_name", String.class), Kind.valueOf(r.get("kind", String.class)), r.get("sport", String.class),
            r.get("city", String.class), r.get("play_date", LocalDate.class), r.get("note", String.class), Status.valueOf(r.get("status", String.class)), r.get("created_at", Instant.class),
            r.get("expires_at", Instant.class), r.get("responses", Long.class).intValue(), r.get("reports", Long.class).intValue(), r.get("hidden_reason", String.class));
    }
}
