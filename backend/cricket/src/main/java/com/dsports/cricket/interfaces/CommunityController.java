package com.dsports.cricket.interfaces;

import com.dsports.cricket.application.port.CommunityRepository.Follow;
import com.dsports.cricket.application.port.CommunityRepository.Kind;
import com.dsports.cricket.application.port.CommunityRepository.Reason;
import com.dsports.cricket.application.port.CommunityRepository.TargetType;
import com.dsports.cricket.application.usecase.CommunityUseCase;
import com.dsports.cricket.application.usecase.CommunityUseCase.FeedItem;
import com.dsports.cricket.application.usecase.CommunityUseCase.MyPost;
import com.dsports.cricket.application.usecase.CommunityUseCase.NewPost;
import com.dsports.cricket.application.usecase.CommunityUseCase.PostView;
import com.dsports.cricket.application.usecase.CommunityUseCase.ReportView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Community: "Looking for" posts, responses, reports, follows and the feed. Browsing posts is public; everything else needs a sign-in. There is no messaging. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Cricket community")
public class CommunityController {

    private final CommunityUseCase community;

    public CommunityController(CommunityUseCase community) {
        this.community = community;
    }

    public record PostRequest(@NotNull Kind kind, @NotNull @Size(max = 30) String sport, @NotNull @Size(max = 60) String city, @NotNull LocalDate playDate,
                              @Size(max = 300) String note, @NotNull @Size(max = 40) String authorName) {
    }

    public record RespondRequest(@NotNull @Size(max = 40) String name, @Size(max = 140) String message) {
    }

    public record ReportRequest(@NotNull Reason reason, @Size(max = 200) String detail) {
    }

    public record FollowRequest(@NotNull TargetType type, @NotNull UUID targetId) {
    }

    public record HideRequest(@NotNull @Size(min = 3, max = 200) String reason) {
    }

    @GetMapping("/community/posts")
    @Operation(summary = "Open \"Looking for\" posts", description = "Public. Active posts that have not expired, soonest play day first. Filter by kind, city, sport and day. No author id, contact detail or response text is shown.")
    public Flux<PostView> browse(Authentication authentication, @RequestParam(required = false) Kind kind, @RequestParam(required = false) @Size(max = 60) String city,
                                 @RequestParam(required = false) @Size(max = 30) String sport, @RequestParam(required = false) LocalDate date) {
        return community.browse(Principals.userOrNull(authentication), kind, city, sport, date);
    }

    @PostMapping("/community/posts")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Post what you are looking for", description = "Signed in. At most 5 open posts per person. Links, e-mail addresses and phone numbers are refused: people answer through DSports.")
    public Mono<PostView> create(Authentication authentication, @Valid @RequestBody PostRequest r) {
        return community.create(Principals.actor(authentication), new NewPost(r.kind(), r.sport(), r.city(), r.playDate(), r.note(), r.authorName()));
    }

    @GetMapping("/community/posts/mine")
    @Operation(summary = "My posts with the responses to them", description = "Signed in. Responses (a name and one short note each) are shown only here, to the author.")
    public Flux<MyPost> mine(Authentication authentication) {
        return community.mine(Principals.actor(authentication));
    }

    @DeleteMapping("/community/posts/{postId}")
    @Operation(summary = "Close my post")
    public Mono<PostView> close(Authentication authentication, @PathVariable UUID postId) {
        return community.close(Principals.actor(authentication), postId);
    }

    @PostMapping("/community/posts/{postId}/respond")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Say you are interested", description = "Signed in. One response per person: your name and an optional note of up to 140 characters, shown only to the author. It is not a conversation.")
    public Mono<Void> respond(Authentication authentication, @PathVariable UUID postId, @Valid @RequestBody RespondRequest r) {
        return community.respond(Principals.actor(authentication), postId, r.name(), r.message());
    }

    @PostMapping("/community/posts/{postId}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Report a post", description = "Signed in. Once per person. Three different reporters hide the post until an admin reviews it.")
    public Mono<Void> report(Authentication authentication, @PathVariable UUID postId, @Valid @RequestBody ReportRequest r) {
        return community.report(Principals.actor(authentication), postId, r.reason(), r.detail());
    }

    @GetMapping("/community/follows")
    @Operation(summary = "Who I follow")
    public Flux<Follow> follows(Authentication authentication) {
        return community.follows(Principals.actor(authentication));
    }

    @PostMapping("/community/follows")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Follow a team or a player", description = "A team that has played a match (or one of your own) and a player with a public profile can be followed, up to 100.")
    public Mono<Void> follow(Authentication authentication, @Valid @RequestBody FollowRequest r) {
        return community.follow(Principals.actor(authentication), r.type(), r.targetId());
    }

    @DeleteMapping("/community/follows/{type}/{targetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Stop following")
    public Mono<Void> unfollow(Authentication authentication, @PathVariable TargetType type, @PathVariable UUID targetId) {
        return community.unfollow(Principals.actor(authentication), type, targetId);
    }

    @GetMapping("/community/feed")
    @Operation(summary = "Results and posts from the teams and players I follow", description = "Signed in. Finished matches of followed teams (and the teams of followed players) and open posts of followed players with a public profile, newest first.")
    public Mono<List<FeedItem>> feed(Authentication authentication) {
        return community.feed(Principals.actor(authentication));
    }

    // ---- moderation (admin) ----

    @GetMapping("/admin/community/reports")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Reported posts with their reports", description = "Admin only. Posts that were hidden show first; reporters are not identified.")
    public Flux<ReportView> reports(Authentication authentication) {
        return community.reports(Principals.actor(authentication));
    }

    @PostMapping("/admin/community/posts/{postId}/hide")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Hide a post", description = "Admin only. A reason is required and kept with the post.")
    public Mono<PostView> hide(Authentication authentication, @PathVariable UUID postId, @Valid @RequestBody HideRequest r) {
        return community.hide(Principals.actor(authentication), postId, r.reason());
    }

    @PostMapping("/admin/community/posts/{postId}/unhide")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Restore a hidden post", description = "Admin only.")
    public Mono<PostView> unhide(Authentication authentication, @PathVariable UUID postId) {
        return community.unhide(Principals.actor(authentication), postId);
    }
}
