package com.dsports.cricket.interfaces;

import com.dsports.cricket.application.result.TournamentResults.AwardsView;
import com.dsports.cricket.application.result.TournamentResults.FixtureView;
import com.dsports.cricket.application.result.TournamentResults.LeaderboardsView;
import com.dsports.cricket.application.result.TournamentResults.Points;
import com.dsports.cricket.application.result.TournamentResults.StandingsView;
import com.dsports.cricket.application.result.TournamentResults.TournamentSummary;
import com.dsports.cricket.application.result.TournamentResults.TournamentView;
import com.dsports.cricket.application.usecase.Actor;
import com.dsports.cricket.application.usecase.TournamentUseCase;
import com.dsports.cricket.domain.model.BallType;
import com.dsports.cricket.domain.tournament.Tournament;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Tournaments. Reading is public (a tournament page, fixtures, the points table, leaderboards and awards hold only names and match figures); creating needs a sign-in and
 * every change is for the organiser alone, decided in the use case. Thin: no rule lives here.
 */
@RestController
@RequestMapping(path = "/api/v1/tournaments", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Cricket tournaments")
public class TournamentController {

    private final TournamentUseCase tournaments;

    public TournamentController(TournamentUseCase tournaments) {
        this.tournaments = tournaments;
    }

    public record PointsRequest(@Min(0) @Max(10) int win, @Min(0) @Max(10) int tie, @Min(0) @Max(10) int noResult) {
    }

    public record CreateRequest(@NotBlank @Size(max = 120) String name, @Size(max = 80) String city, LocalDate startsOn, LocalDate endsOn, Tournament.Format format,
                                @Min(1) @Max(100) int overs, BallType ballType, @Min(4) @Max(10) Integer ballsPerOver, @Min(2) @Max(11) Integer playersPerSide,
                                @Valid PointsRequest points) {
    }

    public record UpdateRequest(@NotBlank @Size(max = 120) String name, @Size(max = 80) String city, LocalDate startsOn, LocalDate endsOn, @Min(0) int expectedVersion) {
    }

    public record TeamRequest(@NotNull UUID teamId) {
    }

    public record DecideRequest(@NotNull UUID winnerTeamId, @NotBlank @Size(min = 3, max = 200) String reason) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a tournament", description = "A league (every team plays every other once) or a knockout. Points default to 2 for a win, 1 for a tie and 1 for no result. You become its organiser. No entry fees.")
    public Mono<TournamentView> create(Authentication authentication, @Valid @RequestBody CreateRequest r) {
        var points = r.points() == null ? null : new Points(r.points().win(), r.points().tie(), r.points().noResult());
        return tournaments.create(Principals.actor(authentication), new TournamentUseCase.CreateCommand(r.name(), r.city(), r.startsOn(), r.endsOn(), r.format(), r.overs(), r.ballType(),
            r.ballsPerOver(), r.playersPerSide(), points));
    }

    @GetMapping
    @Operation(summary = "Tournaments", description = "Public list, newest first. Filter by city (any case) or status.")
    public Flux<TournamentSummary> list(@RequestParam(required = false) String city, @RequestParam(required = false) Tournament.Status status,
                                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return tournaments.listPublic(city, status, page, size);
    }

    @GetMapping("/mine")
    @Operation(summary = "Tournaments I organise")
    public Flux<TournamentSummary> mine(Authentication authentication) {
        return tournaments.listMine(Principals.actor(authentication));
    }

    @GetMapping("/{id}")
    @Operation(summary = "A tournament with its teams", description = "Public. The 'organiser' flag is true only for the signed-in organiser.")
    @ApiResponses({@ApiResponse(responseCode = "200", description = "The tournament"), @ApiResponse(responseCode = "404", description = "No such tournament")})
    public Mono<TournamentView> get(Authentication authentication, @PathVariable UUID id) {
        return tournaments.get(Principals.userOrNull(authentication), id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change a tournament's name, city or dates", description = "Organiser only. Send the version you last saw; a stale edit is refused with 409.")
    public Mono<TournamentView> update(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody UpdateRequest r) {
        return tournaments.update(Principals.actor(authentication), id, r.name(), r.city(), r.startsOn(), r.endsOn(), r.expectedVersion());
    }

    @PostMapping("/{id}/teams")
    @Operation(summary = "Add a team", description = "Organiser only, and only before the fixtures are made. A team can be in a tournament once.")
    public Mono<TournamentView> addTeam(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody TeamRequest r) {
        return tournaments.addTeam(Principals.actor(authentication), id, r.teamId());
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/{id}/teams/{teamId}")
    @Operation(summary = "Remove a team", description = "Organiser only, and only before the fixtures are made (afterwards a team cannot leave).")
    public Mono<TournamentView> removeTeam(Authentication authentication, @PathVariable UUID id, @PathVariable UUID teamId) {
        return tournaments.removeTeam(Principals.actor(authentication), id, teamId);
    }

    @PostMapping("/{id}/fixtures")
    @Operation(summary = "Make the fixtures", description = "Organiser only. A league gets every pair once; a knockout gets its first round with byes. Each fixture is an ordinary match you set up and share scoring of. At least two teams.")
    public Mono<TournamentView> generate(Authentication authentication, @PathVariable UUID id) {
        return tournaments.generateFixtures(Principals.actor(authentication), id);
    }

    @PostMapping("/{id}/rounds/next")
    @Operation(summary = "Make the next knockout round", description = "Organiser only. When every match of the latest round has a winner; finishes the tournament when one team is left.")
    public Mono<TournamentView> nextRound(Authentication authentication, @PathVariable UUID id) {
        return tournaments.nextRound(Principals.actor(authentication), id);
    }

    @PostMapping("/{id}/complete")
    @Operation(summary = "Finish a league", description = "Organiser only, once every match has a result.")
    public Mono<TournamentView> complete(Authentication authentication, @PathVariable UUID id) {
        return tournaments.complete(Principals.actor(authentication), id);
    }

    @PostMapping("/{id}/fixtures/{fixtureId}/decision")
    @Operation(summary = "Decide a knockout match that has no winner", description = "Organiser only. For a match that ended tied, was abandoned or had no result. The reason is kept with who decided and when.")
    public Mono<FixtureView> decide(Authentication authentication, @PathVariable UUID id, @PathVariable UUID fixtureId, @Valid @RequestBody DecideRequest r) {
        return tournaments.decide(Principals.actor(authentication), id, fixtureId, r.winnerTeamId(), r.reason());
    }

    @GetMapping("/{id}/fixtures")
    @Operation(summary = "Fixtures with their state and result", description = "Public.")
    public Flux<FixtureView> fixtures(@PathVariable UUID id) {
        return tournaments.fixtures(id);
    }

    @GetMapping("/{id}/table")
    @Operation(summary = "Points table with net run rate", description = "Public. Worked out from the scored matches on every call, so a finished result is in it at once.")
    public Mono<StandingsView> table(@PathVariable UUID id) {
        return tournaments.table(id);
    }

    @GetMapping("/{id}/leaderboards")
    @Operation(summary = "Most runs, wickets and sixes; best strike rate and economy", description = "Public. Strike rate and economy only count players with the minimum number of balls shown in the response.")
    public Mono<LeaderboardsView> leaderboards(@PathVariable UUID id) {
        return tournaments.leaderboards(id);
    }

    @GetMapping("/{id}/awards")
    @Operation(summary = "Player of the match and player of the tournament", description = "Public. Chosen by a points formula (the weights are in the response) and each award shows how its points were earned.")
    public Mono<AwardsView> awards(@PathVariable UUID id) {
        return tournaments.awards(id);
    }
}
