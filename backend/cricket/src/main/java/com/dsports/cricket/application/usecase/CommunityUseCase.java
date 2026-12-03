package com.dsports.cricket.application.usecase;

import com.dsports.cricket.application.port.CommunityRepository;
import com.dsports.cricket.application.port.CommunityRepository.Follow;
import com.dsports.cricket.application.port.CommunityRepository.Kind;
import com.dsports.cricket.application.port.CommunityRepository.Post;
import com.dsports.cricket.application.port.CommunityRepository.PostFilter;
import com.dsports.cricket.application.port.CommunityRepository.Reason;
import com.dsports.cricket.application.port.CommunityRepository.Report;
import com.dsports.cricket.application.port.CommunityRepository.Response;
import com.dsports.cricket.application.port.CommunityRepository.Status;
import com.dsports.cricket.application.port.CommunityRepository.TargetType;
import com.dsports.cricket.application.port.TeamRepository;
import com.dsports.cricket.domain.exception.CricketDomainException;
import com.dsports.cricket.domain.exception.CricketErrorCode;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * "Looking for" posts, the follow feed and moderation.
 * <ul>
 *   <li><b>No messaging.</b> A response is one short note per person, seen only by the post's author and the responder. Nothing here lets two people talk.</li>
 *   <li><b>No contact details in public text.</b> Links, e-mail addresses and long digit runs (phone numbers) are refused in every free-text field, on the server.</li>
 *   <li><b>Limits.</b> At most {@value #MAX_OPEN_POSTS} open posts per person, {@value #MAX_RESPONSES_PER_POST} responses per post, {@value #MAX_FOLLOWS} follows per person (plus a per-minute limit on the routes).</li>
 *   <li><b>Moderation.</b> Anyone signed in can report a post once; {@value #AUTO_HIDE_REPORTS} different reporters hide it until an admin looks; an admin can hide or restore any post with a reason.</li>
 *   <li><b>Expiry.</b> A post is open until the end of its play day (at most {@value #MAX_DAYS_AHEAD} days ahead) and can be closed by its author earlier.</li>
 * </ul>
 */
public class CommunityUseCase {

    public static final int MAX_OPEN_POSTS = 5;
    public static final int MAX_RESPONSES_PER_POST = 50;
    public static final int MAX_FOLLOWS = 100;
    public static final int AUTO_HIDE_REPORTS = 3;
    public static final int MAX_DAYS_AHEAD = 60;
    private static final int FEED_SIZE = 30;
    private static final Pattern LINK = Pattern.compile("(?i)(https?:|www\\.|@|\\.(com|in|org|net|co|io|me|app)\\b)");
    private static final Pattern NAME = Pattern.compile("^[\\p{L}][\\p{L} .'-]{1,39}$");
    private static final Pattern PLACE = Pattern.compile("^[\\p{L}][\\p{L} .'-]{1,59}$");

    private final CommunityRepository repo;
    private final TeamRepository teams;
    private final PlayInsightsUseCase insights;
    private final Clock clock;

    public CommunityUseCase(CommunityRepository repo, TeamRepository teams, PlayInsightsUseCase insights, Clock clock) {
        this.repo = repo;
        this.teams = teams;
        this.insights = insights;
        this.clock = clock;
    }

    public record NewPost(Kind kind, String sport, String city, LocalDate playDate, String note, String authorName) {
    }

    /** A post as the viewer sees it. {@code mine} is true for the author; {@code responded} for someone who already answered. No author id is ever shown. */
    public record PostView(UUID id, Kind kind, String sport, String city, LocalDate playDate, String note, String authorName, Status status, Instant expiresAt,
                           int responses, boolean mine, boolean responded) {
    }

    public record ResponseView(String name, String message, Instant at) {
    }

    public record MyPost(PostView post, List<ResponseView> responses) {
    }

    public record ReportView(PostView post, String hiddenReason, int reports, List<ReportLine> lines) {
    }

    public record ReportLine(Reason reason, String detail, Instant at) {
    }

    public record FeedItem(String type, Instant at, String text, UUID matchId, PostView post) {
    }

    // ---------------------------------------------------------------------------------------------------- posts

    public Flux<PostView> browse(UUID viewer, Kind kind, String city, String sport, LocalDate date) {
        var filter = new PostFilter(kind, blankToNull(city), blankToNull(sport), date);
        return repo.findOpen(filter, clock.instant(), 50).concatMap(p -> view(p, viewer));
    }

    public Mono<PostView> create(Actor actor, NewPost n) {
        var now = clock.instant();
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        String name = clean(n.authorName());
        String city = clean(n.city());
        String sport = clean(n.sport());
        String note = n.note() == null || n.note().isBlank() ? null : clean(n.note());
        if (n.kind() == null || name == null || !NAME.matcher(name).matches() || noContact(name)) {
            return invalid("Give your name (letters only, at most 40) and what you are looking for.");
        }
        if (city == null || !PLACE.matcher(city).matches() || sport == null || !PLACE.matcher(sport).matches() || sport.length() > 30) {
            return invalid("Give a city and a sport (letters only).");
        }
        if (n.playDate() == null || n.playDate().isBefore(today.minusDays(1)) || n.playDate().isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            return invalid("Choose a day from today to " + MAX_DAYS_AHEAD + " days ahead.");
        }
        if (note != null && (note.length() > 300 || noContact(note))) {
            return invalid("Keep the note under 300 characters, without links, e-mail addresses or phone numbers. People answer through DSports.");
        }
        var expires = n.playDate().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        if (!expires.isAfter(now)) {
            return invalid("That day is already over.");
        }
        return repo.countOpenByAuthor(actor.id(), now).flatMap(open -> {
            if (open >= MAX_OPEN_POSTS) {
                return Mono.error(new CricketDomainException(CricketErrorCode.COMMUNITY_LIMIT, "You have " + MAX_OPEN_POSTS + " open posts. Close one before you add another."));
            }
            var post = new Post(UUID.randomUUID(), actor.id(), name, n.kind(), sport, city, n.playDate(), note, Status.ACTIVE, now, expires, 0, 0, null);
            return repo.insert(post).thenReturn(post);
        }).flatMap(p -> view(p, actor.id()));
    }

    public Flux<MyPost> mine(Actor actor) {
        return repo.findByAuthor(actor.id(), 50).concatMap(p -> view(p, actor.id()).flatMap(v -> repo.responsesOf(p.id(), MAX_RESPONSES_PER_POST)
            .map(r -> new ResponseView(r.responderName(), r.message(), r.createdAt())).collectList().map(rs -> new MyPost(v, rs))));
    }

    public Mono<PostView> close(Actor actor, UUID postId) {
        return load(postId).flatMap(p -> {
            if (!p.authorId().equals(actor.id())) {
                return Mono.error(notFound());
            }
            return repo.close(postId, actor.id(), clock.instant()).flatMap(done -> done ? load(postId).flatMap(c -> view(c, actor.id()))
                : Mono.error(new CricketDomainException(CricketErrorCode.POST_CLOSED, "That post is already closed or hidden.")));
        });
    }

    public Mono<Void> respond(Actor actor, UUID postId, String name, String message) {
        var who = clean(name);
        var text = message == null || message.isBlank() ? null : clean(message);
        if (who == null || !NAME.matcher(who).matches() || noContact(who)) {
            return invalid("Give your name (letters only, at most 40).");
        }
        if (text != null && (text.length() > 140 || noContact(text))) {
            return invalid("Keep your note under 140 characters, without links, e-mail addresses or phone numbers.");
        }
        return openPost(postId).flatMap(p -> {
            if (p.authorId().equals(actor.id())) {
                return invalid("This is your own post.");
            }
            return repo.countResponses(postId).flatMap(n -> n >= MAX_RESPONSES_PER_POST
                ? Mono.<Void>error(new CricketDomainException(CricketErrorCode.COMMUNITY_LIMIT, "This post has enough responses."))
                : repo.addResponse(new Response(postId, actor.id(), who, text, clock.instant())).flatMap(added -> added ? Mono.<Void>empty()
                    : Mono.error(new CricketDomainException(CricketErrorCode.ALREADY_DONE, "You already responded to this post."))));
        });
    }

    // ---------------------------------------------------------------------------------------------------- reports and moderation

    public Mono<Void> report(Actor actor, UUID postId, Reason reason, String detail) {
        var text = detail == null || detail.isBlank() ? null : clean(detail);
        if (reason == null || (text != null && text.length() > 200)) {
            return invalid("Choose a reason (and keep the detail under 200 characters).");
        }
        return load(postId).flatMap(p -> {
            if (p.authorId().equals(actor.id())) {
                return invalid("This is your own post. You can close it instead.");
            }
            return repo.addReport(postId, new Report(actor.id(), reason, text, clock.instant())).flatMap(added -> {
                if (!added) {
                    return Mono.<Void>error(new CricketDomainException(CricketErrorCode.ALREADY_DONE, "You already reported this post."));
                }
                return repo.countReports(postId).flatMap(n -> n >= AUTO_HIDE_REPORTS
                    ? repo.hide(postId, null, "Hidden automatically after " + n + " reports; waiting for a person to review it.", clock.instant()).then()
                    : Mono.<Void>empty());
            });
        });
    }

    public Flux<ReportView> reports(Actor actor) {
        requireAdmin(actor);
        return repo.reported(100).concatMap(p -> view(p, actor.id()).flatMap(v -> repo.reportsOf(p.id()).map(r -> new ReportLine(r.reason(), r.detail(), r.createdAt())).collectList()
            .map(lines -> new ReportView(v, p.hiddenReason(), p.reports(), lines))));
    }

    public Mono<PostView> hide(Actor actor, UUID postId, String reason) {
        requireAdmin(actor);
        var why = reason == null ? "" : clean(reason);
        if (why == null || why.length() < 3 || why.length() > 200) {
            return invalid("Give a reason (3 to 200 characters).");
        }
        return load(postId).flatMap(p -> repo.hide(postId, actor.id(), why, clock.instant()).then(load(postId))).flatMap(p -> view(p, actor.id()));
    }

    public Mono<PostView> unhide(Actor actor, UUID postId) {
        requireAdmin(actor);
        return load(postId).flatMap(p -> repo.unhide(postId).then(load(postId))).flatMap(p -> view(p, actor.id()));
    }

    // ---------------------------------------------------------------------------------------------------- follows and feed

    public Mono<Void> follow(Actor actor, TargetType type, UUID target) {
        if (type == null || target == null) {
            return invalid("Choose a team or a player to follow.");
        }
        return allowed(actor, type, target).flatMap(ok -> {
            if (!ok) {
                return Mono.<Void>error(new CricketDomainException(type == TargetType.TEAM ? CricketErrorCode.TEAM_NOT_FOUND : CricketErrorCode.PLAYER_NOT_FOUND, "Not found"));
            }
            return repo.countFollows(actor.id()).flatMap(n -> n >= MAX_FOLLOWS
                ? Mono.<Void>error(new CricketDomainException(CricketErrorCode.COMMUNITY_LIMIT, "You follow " + MAX_FOLLOWS + " already. Unfollow one first."))
                : repo.addFollow(actor.id(), type, target, clock.instant()).then());
        });
    }

    public Mono<Void> unfollow(Actor actor, TargetType type, UUID target) {
        return repo.removeFollow(actor.id(), type, target).then();
    }

    public Flux<Follow> follows(Actor actor) {
        return repo.followsOf(actor.id());
    }

    /** Results of the teams the person follows (and the teams of players they follow) and open posts of followed players with a public profile, newest first. */
    public Mono<List<FeedItem>> feed(Actor actor) {
        return repo.followsOf(actor.id()).collectList().flatMap(follows -> {
            Set<UUID> teamIds = new HashSet<>();
            Set<UUID> playerIds = new HashSet<>();
            for (var f : follows) {
                (f.type() == TargetType.TEAM ? teamIds : playerIds).add(f.targetId());
            }
            return repo.teamsOfPlayers(playerIds).collectList().flatMap(viaPlayers -> {
                teamIds.addAll(viaPlayers);
                var results = insights.feedResults(teamIds, FEED_SIZE).map(r -> new FeedItem("RESULT", r.at(), r.teamA() + " v " + r.teamB() + ": " + r.text(), r.matchId(), null)).collectList();
                var posts = repo.openPostsOfPlayers(playerIds, clock.instant(), FEED_SIZE).concatMap(p -> view(p, actor.id())).map(v -> new FeedItem("POST", null, null, null, v)).collectList();
                return Mono.zip(results, posts).map(pair -> {
                    var all = new ArrayList<FeedItem>(pair.getT1());
                    all.addAll(pair.getT2());
                    all.sort(Comparator.comparing((FeedItem i) -> i.at() == null ? Instant.EPOCH : i.at()).reversed());
                    return all.size() > FEED_SIZE ? all.subList(0, FEED_SIZE) : all;
                });
            });
        });
    }

    // ---------------------------------------------------------------------------------------------------- helpers

    private Mono<Boolean> allowed(Actor actor, TargetType type, UUID target) {
        if (type == TargetType.PLAYER) {
            return repo.playerIsPublic(target);
        }
        return teams.findMine(actor.id()).any(t -> t.getId().equals(target)).flatMap(own -> own ? Mono.just(true) : repo.teamHasPublicMatch(target));
    }

    private Mono<PostView> view(Post p, UUID viewer) {
        boolean mine = viewer != null && viewer.equals(p.authorId());
        Mono<Boolean> responded = viewer == null || mine ? Mono.just(false) : repo.hasResponded(p.id(), viewer);
        return responded.map(r -> new PostView(p.id(), p.kind(), p.sport(), p.city(), p.playDate(), p.note(), p.authorName(), p.status(), p.expiresAt(), p.responses(), mine, r));
    }

    private Mono<Post> load(UUID id) {
        return repo.findById(id).switchIfEmpty(Mono.error(notFound()));
    }

    /** A post a stranger can act on: active and not past its expiry. Anything else is "not found". */
    private Mono<Post> openPost(UUID id) {
        return load(id).filter(p -> p.status() == Status.ACTIVE && p.expiresAt().isAfter(clock.instant())).switchIfEmpty(Mono.error(notFound()));
    }

    private static CricketDomainException notFound() {
        return new CricketDomainException(CricketErrorCode.POST_NOT_FOUND, "Post not found");
    }

    private static <T> Mono<T> invalid(String message) {
        return Mono.error(new CricketDomainException(CricketErrorCode.VALIDATION_ERROR, message));
    }

    private static void requireAdmin(Actor actor) {
        if (!actor.admin()) {
            throw new CricketDomainException(CricketErrorCode.POST_NOT_FOUND, "Not found");
        }
    }

    private static String clean(String s) {
        return s == null ? null : s.strip().replaceAll("\\s+", " ");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** A link, an e-mail address or a run of 6 or more digits (a phone number, even with spaces or dashes in it). */
    static boolean noContact(String text) {
        return LINK.matcher(text).find() || text.replaceAll("[\\s.\\-()+]", "").matches(".*\\d{6,}.*");
    }
}
