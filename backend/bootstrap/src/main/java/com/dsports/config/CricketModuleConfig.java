package com.dsports.config;

import com.dsports.cricket.application.port.BookingLookupPort;
import com.dsports.cricket.application.port.ClaimRepository;
import com.dsports.cricket.application.port.CustomerDirectoryPort;
import com.dsports.cricket.application.port.MatchRepository;
import com.dsports.cricket.application.port.PlayerRepository;
import com.dsports.cricket.application.port.ScoringStore;
import com.dsports.cricket.application.port.TeamRepository;
import com.dsports.cricket.application.usecase.ManageMatchesUseCase;
import com.dsports.cricket.application.usecase.ManagePlayersUseCase;
import com.dsports.cricket.application.usecase.ManageTeamsUseCase;
import com.dsports.cricket.application.usecase.PlayerClaimsUseCase;
import com.dsports.cricket.application.usecase.PlayerStatsUseCase;
import com.dsports.cricket.application.usecase.PublicMatchesUseCase;
import com.dsports.cricket.application.usecase.ScoringUseCase;
import com.dsports.cricket.infrastructure.persistence.ClaimR2dbcRepositoryAdapter;
import com.dsports.cricket.infrastructure.persistence.MatchR2dbcRepositoryAdapter;
import com.dsports.cricket.infrastructure.persistence.PlayerR2dbcRepositoryAdapter;
import com.dsports.cricket.infrastructure.persistence.ScoringJsonCodec;
import com.dsports.cricket.infrastructure.persistence.ScoringR2dbcStore;
import com.dsports.cricket.infrastructure.persistence.SpringR2dbcMatchRepository;
import com.dsports.cricket.infrastructure.persistence.SpringR2dbcPlayerRepository;
import com.dsports.cricket.infrastructure.persistence.SpringR2dbcTeamRepository;
import com.dsports.cricket.infrastructure.persistence.TeamR2dbcRepositoryAdapter;
import com.dsports.shared.application.TransactionRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.r2dbc.core.DatabaseClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Wires the cricket module. The module owns its tables; the one place it reads another module's data (who a claimant is) is a port connected here. */
@Configuration
public class CricketModuleConfig {

    @Bean
    public PlayerRepository playerRepository(SpringR2dbcPlayerRepository repository) {
        return new PlayerR2dbcRepositoryAdapter(repository);
    }

    @Bean
    public TeamRepository teamRepository(SpringR2dbcTeamRepository repository, DatabaseClient databaseClient) {
        return new TeamR2dbcRepositoryAdapter(repository, databaseClient);
    }

    @Bean
    public ClaimRepository claimRepository(DatabaseClient databaseClient) {
        return new ClaimR2dbcRepositoryAdapter(databaseClient);
    }

    /** Names and emails of customers, read from the identity data, shown only to the person who must decide a claim. */
    @Bean
    public CustomerDirectoryPort customerDirectoryPort(DatabaseClient databaseClient) {
        return new CustomerDirectoryPort() {
            @Override
            public Mono<UUID> findIdByEmail(String email) {
                return databaseClient.sql("SELECT id FROM customers WHERE lower(email) = lower(:email) AND deleted_at IS NULL")
                    .bind("email", email.trim()).map((row, meta) -> row.get("id", UUID.class)).one();
            }

            @Override
            public Mono<Map<UUID, Person>> describe(Collection<UUID> ids) {
            if (ids.isEmpty()) {
                return Mono.just(Map.<UUID, CustomerDirectoryPort.Person>of());
            }
            return databaseClient.sql("SELECT id, first_name, last_name, email FROM customers WHERE id = ANY(:ids)")
                .bind("ids", ids.toArray(UUID[]::new))
                .map((row, meta) -> Map.entry(row.get("id", UUID.class),
                    new CustomerDirectoryPort.Person(row.get("first_name", String.class) + " " + row.get("last_name", String.class), row.get("email", String.class))))
                .all().collectList().map(entries -> {
                    var result = new HashMap<UUID, CustomerDirectoryPort.Person>();
                    entries.forEach(e -> result.put(e.getKey(), e.getValue()));
                    return result;
                });
            }
        };
    }

    @Bean
    public MatchRepository matchRepository(SpringR2dbcMatchRepository repository, DatabaseClient databaseClient) {
        return new MatchR2dbcRepositoryAdapter(repository, databaseClient);
    }

    /** A venue booking as the cricket module needs it: who made it, whether it is confirmed, for which sport, where and when. Read from the ground module's tables. */
    @Bean
    public BookingLookupPort bookingLookupPort(DatabaseClient databaseClient) {
        return bookingId -> databaseClient.sql("""
                SELECT b.id, b.user_id, b.status, s.slug AS sport_slug, v.name AS venue_name, v.city AS venue_city, b.start_at
                  FROM ground_bookings b JOIN venues v ON v.id = b.venue_id LEFT JOIN sports s ON s.id = b.sport_id
                 WHERE b.id = :id
                """)
            .bind("id", bookingId)
            .map((row, meta) -> new BookingLookupPort.BookingInfo(row.get("id", UUID.class), row.get("user_id", UUID.class), row.get("status", String.class),
                row.get("sport_slug", String.class), row.get("venue_name", String.class), row.get("venue_city", String.class), row.get("start_at", Instant.class)))
            .one();
    }

    @Bean
    public ManageMatchesUseCase manageMatchesUseCase(MatchRepository matchRepository, TeamRepository teamRepository, PlayerRepository playerRepository,
                                                     BookingLookupPort bookingLookupPort, CustomerDirectoryPort customerDirectoryPort, Clock clock) {
        return new ManageMatchesUseCase(matchRepository, teamRepository, playerRepository, bookingLookupPort, customerDirectoryPort, clock);
    }

    @Bean
    public ManagePlayersUseCase managePlayersUseCase(PlayerRepository playerRepository, Clock clock) {
        return new ManagePlayersUseCase(playerRepository, clock);
    }

    @Bean
    public PlayerClaimsUseCase playerClaimsUseCase(PlayerRepository playerRepository, ClaimRepository claimRepository, CustomerDirectoryPort customerDirectoryPort,
                                                   TransactionRunner transactionRunner, Clock clock) {
        return new PlayerClaimsUseCase(playerRepository, claimRepository, customerDirectoryPort, transactionRunner, clock);
    }

    @Bean
    public ScoringStore scoringStore(DatabaseClient databaseClient, TransactionRunner transactionRunner, Clock clock) {
        return new ScoringR2dbcStore(databaseClient, transactionRunner, new ScoringJsonCodec(), clock);
    }

    @Bean
    public ScoringUseCase scoringUseCase(MatchRepository matchRepository, TeamRepository teamRepository, PlayerRepository playerRepository,
                                         CustomerDirectoryPort customerDirectoryPort, ScoringStore scoringStore, Clock clock) {
        return new ScoringUseCase(matchRepository, teamRepository, playerRepository, customerDirectoryPort, scoringStore, clock);
    }

    @Bean
    public PlayerStatsUseCase playerStatsUseCase(PlayerRepository playerRepository, MatchRepository matchRepository, ScoringStore scoringStore) {
        return new PlayerStatsUseCase(playerRepository, matchRepository, scoringStore);
    }

    @Bean
    public PublicMatchesUseCase publicMatchesUseCase(MatchRepository matchRepository, TeamRepository teamRepository, PlayerRepository playerRepository, ScoringStore scoringStore) {
        return new PublicMatchesUseCase(matchRepository, teamRepository, playerRepository, scoringStore);
    }

    @Bean
    public ManageTeamsUseCase manageTeamsUseCase(TeamRepository teamRepository, PlayerRepository playerRepository, Clock clock) {
        return new ManageTeamsUseCase(teamRepository, playerRepository, clock);
    }

    // ---- tournaments and scorer invites ----

    @Bean
    public com.dsports.cricket.application.port.TournamentRepository tournamentRepository(DatabaseClient databaseClient) {
        return new com.dsports.cricket.infrastructure.persistence.TournamentR2dbcRepositoryAdapter(databaseClient);
    }

    @Bean
    public com.dsports.cricket.application.port.ScorerInviteRepository scorerInviteRepository(DatabaseClient databaseClient) {
        return new com.dsports.cricket.infrastructure.persistence.ScorerInviteR2dbcRepositoryAdapter(databaseClient);
    }

    /** The weights of the player awards and the minimum balls for strike rate and economy are configuration (app.cricket.tournament.*), shown to everyone with the awards. */
    @Bean
    public com.dsports.cricket.application.usecase.TournamentUseCase tournamentUseCase(com.dsports.cricket.application.port.TournamentRepository tournamentRepository,
            TeamRepository teamRepository, MatchRepository matchRepository, ManageMatchesUseCase manageMatchesUseCase, ScoringStore scoringStore, TransactionRunner transactionRunner, Clock clock,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.run:1}") int run,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.four:1}") int four,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.six:2}") int six,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.wicket:25}") int wicket,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.maiden:8}") int maiden,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.catch:10}") int catchTaken,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.stumping:12}") int stumping,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.awards.run-out:10}") int runOut,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.leaderboards.min-balls-faced:30}") int minBallsFaced,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.leaderboards.min-balls-bowled:24}") int minBallsBowled,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.tournament.leaderboards.top:10}") int top) {
        return new com.dsports.cricket.application.usecase.TournamentUseCase(tournamentRepository, teamRepository, matchRepository, manageMatchesUseCase, scoringStore, transactionRunner, clock,
            new com.dsports.cricket.domain.tournament.Leaderboards.AwardWeights(run, four, six, wicket, maiden, catchTaken, stumping, runOut),
            new com.dsports.cricket.domain.tournament.Leaderboards.Qualifiers(minBallsFaced, minBallsBowled, top, 6));
    }

    @Bean
    public com.dsports.cricket.application.usecase.ScorerInviteUseCase scorerInviteUseCase(com.dsports.cricket.application.port.ScorerInviteRepository scorerInviteRepository,
            MatchRepository matchRepository, TeamRepository teamRepository, TransactionRunner transactionRunner, Clock clock,
            @org.springframework.beans.factory.annotation.Value("${app.cricket.scorer-invite.ttl:PT48H}") java.time.Duration ttl) {
        return new com.dsports.cricket.application.usecase.ScorerInviteUseCase(scorerInviteRepository, matchRepository, teamRepository, transactionRunner, clock, ttl);
    }

    @Bean
    public com.dsports.cricket.application.port.CommunityRepository communityRepository(DatabaseClient databaseClient) {
        return new com.dsports.cricket.infrastructure.persistence.CommunityR2dbcRepositoryAdapter(databaseClient);
    }

    @Bean
    public com.dsports.cricket.application.usecase.CommunityUseCase communityUseCase(com.dsports.cricket.application.port.CommunityRepository communityRepository, TeamRepository teamRepository,
            com.dsports.cricket.application.usecase.PlayInsightsUseCase playInsightsUseCase, Clock clock) {
        return new com.dsports.cricket.application.usecase.CommunityUseCase(communityRepository, teamRepository, playInsightsUseCase, clock);
    }

    @Bean
    public com.dsports.cricket.application.port.PlayInsightsPort playInsightsPort(DatabaseClient databaseClient) {
        return new com.dsports.cricket.infrastructure.persistence.PlayInsightsR2dbcAdapter(databaseClient);
    }

    @Bean
    public com.dsports.cricket.application.usecase.PlayInsightsUseCase playInsightsUseCase(com.dsports.cricket.application.port.PlayInsightsPort playInsightsPort, TeamRepository teamRepository, ScoringStore scoringStore) {
        return new com.dsports.cricket.application.usecase.PlayInsightsUseCase(playInsightsPort, teamRepository, scoringStore);
    }
}
