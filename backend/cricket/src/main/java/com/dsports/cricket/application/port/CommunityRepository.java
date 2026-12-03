package com.dsports.cricket.application.port;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;

/** Storage for community posts, responses, reports and follows. There is no message storage: a response is one short note. */
public interface CommunityRepository {

    enum Kind { PLAYER, OPPONENT, UMPIRE, SCORER }

    enum Status { ACTIVE, CLOSED, HIDDEN }

    enum Reason { SPAM, ABUSE, PERSONAL, OTHER }

    enum TargetType { TEAM, PLAYER }

    record Post(UUID id, UUID authorId, String authorName, Kind kind, String sport, String city, LocalDate playDate, String note, Status status,
                Instant createdAt, Instant expiresAt, int responses, int reports, String hiddenReason) {
    }

    record Response(UUID postId, UUID responderId, String responderName, String message, Instant createdAt) {
    }

    record Report(UUID reporterId, Reason reason, String detail, Instant createdAt) {
    }

    record Follow(TargetType type, UUID targetId, String name) {
    }

    record PostFilter(Kind kind, String city, String sport, LocalDate date) {
    }

    Mono<Void> insert(Post p);

    Mono<Post> findById(UUID id);

    /** Posts anyone can see: active and not past their expiry. */
    Flux<Post> findOpen(PostFilter filter, Instant now, int limit);

    Flux<Post> findByAuthor(UUID authorId, int limit);

    Mono<Long> countOpenByAuthor(UUID authorId, Instant now);

    /** True when the post was active and is now closed by its author. */
    Mono<Boolean> close(UUID postId, UUID authorId, Instant now);

    /** One response per person; false if this person already responded. */
    Mono<Boolean> addResponse(Response r);

    Mono<Long> countResponses(UUID postId);

    Flux<Response> responsesOf(UUID postId, int limit);

    Mono<Boolean> hasResponded(UUID postId, UUID responderId);

    /** One report per person; false if already reported. */
    Mono<Boolean> addReport(UUID postId, Report r);

    Flux<Report> reportsOf(UUID postId);

    Mono<Long> countReports(UUID postId);

    Flux<Post> reported(int limit);

    /** Hide (ACTIVE to HIDDEN) or restore (HIDDEN to ACTIVE); false if the post was not in the expected state. */
    Mono<Boolean> hide(UUID postId, UUID by, String reason, Instant now);

    Mono<Boolean> unhide(UUID postId);

    // ---- follows and the feed ----

    Mono<Boolean> addFollow(UUID follower, TargetType type, UUID target, Instant now);

    Mono<Boolean> removeFollow(UUID follower, TargetType type, UUID target);

    Mono<Long> countFollows(UUID follower);

    Flux<Follow> followsOf(UUID follower);

    /** A team anyone may follow: it has played (or is playing) a match, which is already public. */
    Mono<Boolean> teamHasPublicMatch(UUID teamId);

    /** A player anyone may follow: linked to an account and not hidden. */
    Mono<Boolean> playerIsPublic(UUID playerId);

    /** Teams the players are members of. */
    Flux<UUID> teamsOfPlayers(Collection<UUID> playerIds);

    /** Open posts written by the accounts of these (public) players. */
    Flux<Post> openPostsOfPlayers(Collection<UUID> playerIds, Instant now, int limit);
}
