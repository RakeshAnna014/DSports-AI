package com.dsports.cricket.interfaces;

import com.dsports.cricket.application.port.ScorerInviteRepository.AuditEntry;
import com.dsports.cricket.application.usecase.ScorerInviteUseCase;
import com.dsports.cricket.application.usecase.ScorerInviteUseCase.Created;
import com.dsports.cricket.application.usecase.ScorerInviteUseCase.InviteView;
import com.dsports.cricket.application.usecase.ScorerInviteUseCase.Redeemed;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Scorer invite links. The creator of a match makes, lists and revokes them; any signed-in person redeems one. All of it needs a sign-in. */
@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Cricket scorer invites")
public class ScorerInviteController {

    private final ScorerInviteUseCase invites;

    public ScorerInviteController(ScorerInviteUseCase invites) {
        this.invites = invites;
    }

    public record RedeemRequest(@NotBlank @Size(min = 20, max = 100) String token) {
    }

    @PostMapping("/matches/{matchId}/scorer-invites")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Make a scorer invite link", description = "Match creator only. The secret is in this response and never again: share the link now. Single use, expires after 48 hours, at most 5 waiting per match.")
    public Mono<Created> create(Authentication authentication, @PathVariable UUID matchId) {
        return invites.create(Principals.actor(authentication), matchId);
    }

    @GetMapping("/matches/{matchId}/scorer-invites")
    @Operation(summary = "Invite links of a match", description = "Match creator only. Status is ACTIVE, USED, REVOKED or EXPIRED; the secret is never shown.")
    public Flux<InviteView> list(Authentication authentication, @PathVariable UUID matchId) {
        return invites.list(Principals.actor(authentication), matchId);
    }

    @DeleteMapping("/matches/{matchId}/scorer-invites/{inviteId}")
    @Operation(summary = "Revoke an invite link that has not been used")
    public Mono<InviteView> revoke(Authentication authentication, @PathVariable UUID matchId, @PathVariable UUID inviteId) {
        return invites.revoke(Principals.actor(authentication), matchId, inviteId);
    }

    @GetMapping("/matches/{matchId}/scorer-invites/audit")
    @Operation(summary = "Who made, used, revoked or was refused an invite link", description = "Match creator only. Newest first; no secrets.")
    public Flux<AuditEntry> audit(Authentication authentication, @PathVariable UUID matchId) {
        return invites.audit(Principals.actor(authentication), matchId);
    }

    @PostMapping("/scorer-invites/redeem")
    @Operation(summary = "Use an invite link", description = "Signed in. Makes you a scorer of that match. A link that is used, expired, revoked or unknown all answer 410 with the same message.")
    public Mono<Redeemed> redeem(Authentication authentication, @Valid @RequestBody RedeemRequest r) {
        return invites.redeem(Principals.actor(authentication), r.token());
    }
}
