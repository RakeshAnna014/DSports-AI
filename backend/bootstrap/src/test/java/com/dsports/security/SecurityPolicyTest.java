package com.dsports.security;

import com.dsports.identity.infrastructure.security.JwtTokenProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.config.EnableWebFlux;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * The real {@link SecurityConfig} and {@link JwtWebFilter} in front of probe endpoints, so the access policy itself is tested (not only the annotations on controllers):
 * who may reach which path, and that a token which is validly signed but not ours, expired, unsigned, tampered or malformed is never accepted.
 */
class SecurityPolicyTest {

    private static final String SECRET = "security-policy-test-secret-security-policy-test-secret-123";
    private static AnnotationConfigApplicationContext context;
    private static WebTestClient client;

    @Configuration
    @EnableWebFlux
    @Import({SecurityConfig.class, JwtWebFilter.class, Probe.class})
    static class Config {
        @Bean
        JwtTokenProvider jwtTokenProvider() {
            return new JwtTokenProvider(SECRET, Duration.ofMinutes(15), Duration.ofDays(7));
        }

        @Bean
        ObjectMapper objectMapper() {
            return com.fasterxml.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
        }
    }

    @RestController
    static class Probe {
        @GetMapping({"/api/auth/login", "/actuator/health", "/actuator/health/liveness", "/actuator/metrics", "/actuator/info", "/actuator/env", "/api/catalog/products",
                "/api/inventory/x", "/api/prices/x", "/api/v1/orders", "/api/admin/anything", "/api/admin/catalog/products", "/api/admin/catalog/products/x/images", "/api/admin/catalog/products/x/attributes", "/api/admin/catalog/products/x/media", "/api/admin/catalog/products/bulk/template", "/api/v1/matches/x/summary-facts", "/api/v1/public/players", "/api/v1/teams/x/insights", "/api/v1/teams/x/head-to-head/y", "/.well-known/jwks.json", "/api/v1/community/posts", "/api/v1/community/posts/mine", "/api/v1/community/posts/x/respond", "/api/v1/community/follows", "/api/v1/community/feed", "/api/v1/admin/community/reports", "/api/v1/tournaments", "/api/v1/tournaments/mine", "/api/v1/tournaments/x", "/api/v1/tournaments/x/fixtures", "/api/v1/tournaments/x/table", "/api/v1/tournaments/x/leaderboards", "/api/v1/tournaments/x/awards", "/api/v1/tournaments/x/teams", "/api/v1/scorer-invites/redeem", "/api/v1/matches/x/scorer-invites", "/api/media/x", "/api/media/x/card", "/api/admin/catalog/sports", "/api/admin/catalog/categories", "/api/admin/catalog/brands", "/api/admin/prices", "/api/admin/inventory", "/api/v1/admin/catalog-managers", "/api/v1/admin/orders", "/api/v1/admin/returns", "/api/v1/admin/sales/lines", "/api/v1/support/staff/cases", "/api/v1/cart", "/api-docs/openapi", "/api/v1/venues", "/api/v1/venues/x/courts/y/slots", "/api/v1/owner/venues", "/api/v1/owner/bookings", "/api/v1/admin/venues", "/api/v1/admin/ground-owners", "/api/v1/admin/ground-owners/audit", "/api/v1/players", "/api/v1/teams", "/api/v1/matches", "/api/v1/matches/x", "/api/v1/matches/x/scorecard", "/api/v1/matches/x/analytics", "/api/v1/players/x/stats", "/api/v1/matches/x/scoring/shots", "/api/v1/players/x/y/stats", "/api/v1/players/stats", "/api/v1/admin/cricket/stats/rebuild", "/api/v1/public/matches/live", "/api/v1/matches/x/scoring", "/api/v1/matches/x/scoring/engine-state", "/api/v1/admin/matches/x/scoring/unlock", "/api/v1/me/bookings",
                "/some/unknown/route"})
        String ok() {
            return "ok";
        }

        @org.springframework.web.bind.annotation.PostMapping({"/api/v1/payments/razorpay/webhook", "/api/v1/payments"})
        String post() {
            return "ok";
        }
    }

    @BeforeAll
    static void start() {
        context = new AnnotationConfigApplicationContext(Config.class);
        client = WebTestClient.bindToApplicationContext(context).build();
    }

    @AfterAll
    static void stop() {
        context.close();
    }

    private static String token(String subject, List<String> roles, String issuer, String audience, Duration life, String secret) {
        var now = Instant.now();
        var builder = Jwts.builder().subject(subject).claim("roles", roles).issuedAt(Date.from(now.minusSeconds(5))).expiration(Date.from(now.plus(life)));
        if (issuer != null) {
            builder.issuer(issuer);
        }
        if (audience != null) {
            builder.audience().add(audience).and();
        }
        return builder.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private static String valid(String... roles) {
        return token("11111111-1111-1111-1111-111111111111", List.of(roles), JwtTokenProvider.DEFAULT_ISSUER, JwtTokenProvider.DEFAULT_AUDIENCE, Duration.ofMinutes(5), SECRET);
    }

    private int status(String path, String bearer) {
        var spec = client.get().uri(path);
        var response = bearer == null ? spec.exchange() : spec.header("Authorization", "Bearer " + bearer).exchange();
        return response.returnResult(String.class).getStatus().value();
    }

    @ParameterizedTest(name = "{0} as {1} -> {2}")
    @CsvSource({
            // public by design
            "/api/auth/login,anonymous,200", "/actuator/health,anonymous,200", "/actuator/health/liveness,anonymous,200", "/api/catalog/products,anonymous,200", "/api/prices/x,anonymous,200", "/api/inventory/x,anonymous,200",
            // everything else needs a signed-in user
            "/api/v1/orders,anonymous,401", "/api/v1/cart,anonymous,401", "/some/unknown/route,anonymous,401", "/actuator/metrics,anonymous,401",
            "/api/v1/orders,customer,200", "/api/v1/cart,customer,200",
            // ground booking: browsing is public, bookings need an account, owner routes need the owner role
            "/api/v1/venues,anonymous,200", "/api/v1/venues/x/courts/y/slots,anonymous,200", "/api/v1/me/bookings,anonymous,401", "/api/v1/me/bookings,customer,200",
            "/api/v1/owner/venues,anonymous,401", "/api/v1/owner/venues,customer,403", "/api/v1/owner/venues,admin,403", "/api/v1/owner/venues,owner,200",
            // venue administration is for administrators only (an owner cannot use it to reach other owners' venues)
            "/api/v1/admin/venues,anonymous,401", "/api/v1/admin/venues,customer,403", "/api/v1/admin/venues,owner,403", "/api/v1/admin/venues,admin,200",
            // cricket players and teams: signed-in users only (the use cases decide who sees what)
            "/api/v1/players,anonymous,401", "/api/v1/players,customer,200", "/api/v1/teams,anonymous,401", "/api/v1/teams,customer,200", "/api/v1/matches,anonymous,401", "/api/v1/matches,customer,200",
            // cricket public scorecards: exactly two read-only routes need no sign-in, decided by path alone (a started match's scorecard, and the live list on its own path);
            // /api/v1/matches is "my matches" whatever its query string says, and a match's setup and every other path under it stay behind a sign-in
            "/api/v1/matches/x/scorecard,anonymous,200", "/api/v1/matches/x/scorecard,customer,200", "/api/v1/matches/x/analytics,anonymous,200", "/api/v1/matches/x/analytics,customer,200",
            "/api/v1/matches/x/y/analytics,anonymous,401", "/api/v1/matches/x/analytic,anonymous,401", "/api/v1/public/matches/live,anonymous,200", "/api/v1/public/matches/live?city=Chennai&page=1&size=5,anonymous,200",
            "/api/v1/public/matches/live,customer,200", "/api/v1/public/matches/live/x,anonymous,401", "/api/v1/public/matches,anonymous,401", "/api/v1/public/matches/livex,anonymous,401",
            "/api/v1/matches?city=Chennai,anonymous,401", "/api/v1/matches?Status=LIVE,anonymous,401", "/api/v1/matches?status=LIVE,customer,200",
            "/api/v1/matches/x,anonymous,401", "/api/v1/matches/x,customer,200", "/api/v1/matches/x/y/scorecard,anonymous,401", "/api/v1/matches/x/scorecards,anonymous,401",
            // a player's career statistics are public (read-only, path only); the rebuild is for administrators; every other path under /api/v1/players needs a sign-in
            "/api/v1/players/x/stats,anonymous,200", "/api/v1/players/x/stats,customer,200", "/api/v1/players/x/y/stats,anonymous,401", "/api/v1/players/stats,anonymous,401", "/api/v1/players/x/statsx,anonymous,401",
            "/api/v1/admin/cricket/stats/rebuild,anonymous,401", "/api/v1/admin/cricket/stats/rebuild,customer,403", "/api/v1/admin/cricket/stats/rebuild,owner,403", "/api/v1/admin/cricket/stats/rebuild,support,403",
            "/api/v1/admin/cricket/stats/rebuild,admin,200",
            // where a ball went (optional, display only): signed-in users only; the use case decides who may score
            "/api/v1/matches/x/scoring/shots,anonymous,401", "/api/v1/matches/x/scoring/shots,customer,200",
            // cricket scoring: signed-in users only (the use case decides who may score); unlocking a locked match is for administrators only
            "/api/v1/matches/x/scoring,anonymous,401", "/api/v1/matches/x/scoring,customer,200",
            "/api/v1/matches/x/scoring/engine-state,anonymous,401", "/api/v1/matches/x/scoring/engine-state,customer,200", "/api/v1/matches/x/scoring/engine-state,owner,200",
            "/api/v1/matches/x/scoring/engine-state,admin,200", "/api/v1/admin/matches/x/scoring/unlock,anonymous,401",
            "/api/v1/admin/matches/x/scoring/unlock,customer,403", "/api/v1/admin/matches/x/scoring/unlock,owner,403", "/api/v1/admin/matches/x/scoring/unlock,support,403", "/api/v1/admin/matches/x/scoring/unlock,admin,200",
            // granting and removing the ground-owner role, and its audit log: administrators only
            "/api/v1/admin/ground-owners,anonymous,401", "/api/v1/admin/ground-owners,customer,403", "/api/v1/admin/ground-owners,owner,403", "/api/v1/admin/ground-owners,support,403", "/api/v1/admin/ground-owners,admin,200",
            "/api/v1/admin/ground-owners/audit,customer,403", "/api/v1/admin/ground-owners/audit,owner,403", "/api/v1/admin/ground-owners/audit,admin,200",
            "/api/v1/owner/bookings,anonymous,401", "/api/v1/owner/bookings,customer,403", "/api/v1/owner/bookings,admin,403", "/api/v1/owner/bookings,owner,200",
            // catalog managers: products, plus a read-only view of sports, categories and brands; nothing else under /api/admin, and no way to hand out roles
            "/api/admin/catalog/products,anonymous,401", "/api/admin/catalog/products,customer,403", "/api/admin/catalog/products,support,403", "/api/admin/catalog/products,catalog,200", "/api/admin/catalog/products,admin,200",
            "/api/admin/catalog/products/x/images,customer,403", "/api/admin/catalog/products/x/images,catalog,200", "/api/admin/catalog/products/x/attributes,catalog,200", "/api/admin/catalog/products/x/attributes,customer,403",
            "/api/admin/catalog/products/bulk/template,anonymous,401", "/api/admin/catalog/products/bulk/template,customer,403", "/api/admin/catalog/products/bulk/template,catalog,200", "/api/admin/catalog/products/bulk/template,support,403", "/api/media/x,anonymous,200", "/api/v1/matches/x/summary-facts,anonymous,200", "/api/v1/public/players,anonymous,200", "/api/v1/teams/x/insights,anonymous,401", "/api/v1/teams/x/insights,customer,200", "/api/v1/teams/x/head-to-head/y,anonymous,401", "/api/v1/teams/x/head-to-head/y,customer,200", "/.well-known/jwks.json,anonymous,200", "/.well-known/jwks.json,customer,200", "/api/v1/community/posts,anonymous,200", "/api/v1/community/posts,customer,200", "/api/v1/community/posts/mine,anonymous,401", "/api/v1/community/posts/mine,customer,200", "/api/v1/community/posts/x/respond,anonymous,401", "/api/v1/community/posts/x/respond,customer,200", "/api/v1/community/follows,anonymous,401", "/api/v1/community/follows,customer,200", "/api/v1/community/feed,anonymous,401", "/api/v1/community/feed,customer,200", "/api/v1/admin/community/reports,anonymous,401", "/api/v1/admin/community/reports,customer,403", "/api/v1/admin/community/reports,admin,200", "/api/v1/tournaments,anonymous,200", "/api/v1/tournaments,customer,200", "/api/v1/tournaments/x,anonymous,200", "/api/v1/tournaments/x,customer,200", "/api/v1/tournaments/x/fixtures,anonymous,200", "/api/v1/tournaments/x/fixtures,customer,200", "/api/v1/tournaments/x/table,anonymous,200", "/api/v1/tournaments/x/table,customer,200", "/api/v1/tournaments/x/leaderboards,anonymous,200", "/api/v1/tournaments/x/leaderboards,customer,200", "/api/v1/tournaments/x/awards,anonymous,200", "/api/v1/tournaments/x/awards,customer,200", "/api/v1/tournaments/mine,anonymous,401", "/api/v1/tournaments/mine,customer,200", "/api/v1/tournaments/x/teams,anonymous,401", "/api/v1/tournaments/x/teams,customer,200", "/api/v1/scorer-invites/redeem,anonymous,401", "/api/v1/scorer-invites/redeem,customer,200", "/api/v1/matches/x/scorer-invites,anonymous,401", "/api/v1/matches/x/scorer-invites,customer,200", "/api/media/x/card,anonymous,200", "/api/admin/catalog/products/x/media,anonymous,401", "/api/admin/catalog/products/x/media,customer,403", "/api/admin/catalog/products/x/media,support,403", "/api/admin/catalog/products/x/media,catalog,200", "/api/admin/catalog/products/x/media,admin,200",
            "/api/admin/catalog/sports,customer,403", "/api/admin/catalog/sports,catalog,200", "/api/admin/catalog/categories,catalog,200", "/api/admin/catalog/brands,catalog,200", "/api/admin/catalog/brands,admin,200",
            "/api/admin/prices,catalog,403", "/api/admin/inventory,catalog,403", "/api/admin/anything,catalog,403", "/api/v1/admin/orders,catalog,403", "/api/v1/admin/returns,catalog,403", "/api/v1/admin/sales/lines,catalog,403",
            "/api/v1/admin/ground-owners,catalog,403", "/api/v1/admin/catalog-managers,catalog,403", "/api/v1/admin/catalog-managers,owner,403", "/api/v1/admin/catalog-managers,customer,403", "/api/v1/admin/catalog-managers,anonymous,401", "/api/v1/admin/catalog-managers,admin,200",
            "/actuator/metrics,catalog,403", "/api/v1/owner/venues,catalog,403",
            // staff and admin areas
            "/api/admin/anything,anonymous,401", "/api/admin/anything,customer,403", "/api/admin/anything,support,403", "/api/admin/anything,admin,200",
            "/api/v1/admin/sales/lines,anonymous,401", "/api/v1/admin/sales/lines,customer,403", "/api/v1/admin/sales/lines,planner,403", "/api/v1/admin/sales/lines,admin,200",
            "/api/v1/support/staff/cases,customer,403", "/api/v1/support/staff/cases,support,200", "/api/v1/support/staff/cases,admin,200",
            // operational endpoints other than the health probes are for administrators only
            "/actuator/metrics,customer,403", "/actuator/info,customer,403", "/actuator/env,customer,403", "/actuator/metrics,support,403", "/actuator/metrics,admin,200", "/actuator/info,admin,200",
    })
    void accessPolicy(String path, String who, int expected) {
        String bearer = switch (who) {
            case "anonymous" -> null;
            case "customer" -> valid("CUSTOMER");
            case "support" -> valid("CUSTOMER", "SUPPORT_EXECUTIVE");
            case "planner" -> valid("CUSTOMER", "SALES_PLANNER");
            case "admin" -> valid("CUSTOMER", "ADMIN");
            case "owner" -> valid("CUSTOMER", "GROUND_OWNER");
            case "catalog" -> valid("CUSTOMER", "CATALOG_MANAGER");
            default -> throw new IllegalArgumentException(who);
        };
        org.assertj.core.api.Assertions.assertThat(status(path, bearer)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} {1} without a token -> 401")
    @CsvSource({"POST,/api/v1/matches/x/scorecard", "PUT,/api/v1/matches/x/scorecard", "DELETE,/api/v1/matches/x/scorecard", "POST,/api/v1/matches/x/analytics", "PUT,/api/v1/matches/x/analytics", "DELETE,/api/v1/matches/x/analytics", "POST,/api/v1/public/matches/live", "PUT,/api/v1/public/matches/live",
            "DELETE,/api/v1/public/matches/live", "POST,/api/v1/matches", "HEAD,/api/v1/matches/x/scorecard", "POST,/api/v1/players/x/stats", "PUT,/api/v1/players/x/stats", "DELETE,/api/v1/players/x/stats", "PUT,/api/v1/players/me/public-profile", "GET,/api/v1/players/me/public-profile"})
    void thePublicCricketRoutesAreReadOnlyOtherMethodsStillNeedASignIn(String method, String path) {
        client.method(org.springframework.http.HttpMethod.valueOf(method)).uri(path).exchange().expectStatus().isUnauthorized();
    }

    /** The old shared-path design opened /api/v1/matches when a status parameter was present; the path alone decides now, so no spelling of the parameter can open it. */
    @ParameterizedTest(name = "/api/v1/matches?{0} without a token -> 401")
    @ValueSource(strings = {"status=LIVE", "status=live", "status=%4CIVE", "status=LIVE&status=X", "status=LIVE,FINISHED", "status=LIVE&city=Chennai", "status=", "status", "STATUS=LIVE",
            "status=LIVE&size=5&page=0"})
    void theMyMatchesPathNeedsASignInWhateverTheQueryStringSays(String query) {
        client.get().uri(java.net.URI.create("/api/v1/matches?" + query)).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void theRazorpayWebhookIsOpenToAPostWithoutASignInAndNothingElseAroundItIs() {
        org.assertj.core.api.Assertions.assertThat(client.post().uri("/api/v1/payments/razorpay/webhook").exchange().returnResult(String.class).getStatus().value()).isEqualTo(200);
        org.assertj.core.api.Assertions.assertThat(client.get().uri("/api/v1/payments/razorpay/webhook").exchange().returnResult(String.class).getStatus().value()).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(client.post().uri("/api/v1/payments").exchange().returnResult(String.class).getStatus().value()).as("creating a payment still needs a sign-in").isEqualTo(401);
    }

    @Test
    void aValidlySignedTokenForAnotherAudienceOrIssuerIsRefused() {
        var id = "11111111-1111-1111-1111-111111111111";
        org.assertj.core.api.Assertions.assertThat(status("/api/v1/orders", token(id, List.of("ADMIN"), JwtTokenProvider.DEFAULT_ISSUER, "another-service", Duration.ofMinutes(5), SECRET))).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(status("/api/v1/orders", token(id, List.of("ADMIN"), "someone-else", JwtTokenProvider.DEFAULT_AUDIENCE, Duration.ofMinutes(5), SECRET))).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(status("/api/v1/orders", token(id, List.of("ADMIN"), null, null, Duration.ofMinutes(5), SECRET))).isEqualTo(401);
    }

    @Test
    void expiredWrongSecretUnsignedTamperedAndMalformedTokensAreRefused() {
        var id = "11111111-1111-1111-1111-111111111111";
        var path = "/api/admin/anything";
        org.assertj.core.api.Assertions.assertThat(status(path, token(id, List.of("ADMIN"), JwtTokenProvider.DEFAULT_ISSUER, JwtTokenProvider.DEFAULT_AUDIENCE, Duration.ofSeconds(-120), SECRET))).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(status(path, token(id, List.of("ADMIN"), JwtTokenProvider.DEFAULT_ISSUER, JwtTokenProvider.DEFAULT_AUDIENCE, Duration.ofMinutes(5),
                "a-completely-different-secret-a-completely-different-secret-9999"))).isEqualTo(401);
        var unsigned = Jwts.builder().subject(id).claim("roles", List.of("ADMIN")).issuer(JwtTokenProvider.DEFAULT_ISSUER).audience().add(JwtTokenProvider.DEFAULT_AUDIENCE).and()
                .expiration(Date.from(Instant.now().plusSeconds(300))).compact();
        org.assertj.core.api.Assertions.assertThat(status(path, unsigned)).isEqualTo(401);
        var good = valid("CUSTOMER");
        var tampered = good.substring(0, good.length() - 4) + "AAAA";
        org.assertj.core.api.Assertions.assertThat(status(path, tampered)).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(status(path, "not.a.jwt")).isEqualTo(401);
        org.assertj.core.api.Assertions.assertThat(status(path, "")).isEqualTo(401);
    }

    @Test
    void aRolesClaimInTheWrongShapeNeverGrantsAnything() {
        var now = Instant.now();
        var asString = Jwts.builder().subject("11111111-1111-1111-1111-111111111111").claim("roles", "ADMIN").issuer(JwtTokenProvider.DEFAULT_ISSUER).audience().add(JwtTokenProvider.DEFAULT_AUDIENCE).and()
                .expiration(Date.from(now.plusSeconds(300))).signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        var missing = Jwts.builder().subject("11111111-1111-1111-1111-111111111111").issuer(JwtTokenProvider.DEFAULT_ISSUER).audience().add(JwtTokenProvider.DEFAULT_AUDIENCE).and()
                .expiration(Date.from(now.plusSeconds(300))).signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        org.assertj.core.api.Assertions.assertThat(status("/api/admin/anything", asString)).isIn(401, 403);
        org.assertj.core.api.Assertions.assertThat(status("/api/admin/anything", missing)).isIn(401, 403);
    }

    @Test
    void anAuthorisationHeaderThatIsNotBearerIsIgnoredNotTrusted() {
        client.get().uri("/api/admin/anything").header("Authorization", "Basic YWRtaW46YWRtaW4=").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/orders").header("X-User-Id", "11111111-1111-1111-1111-111111111111").header("X-Roles", "ADMIN").exchange().expectStatus().isUnauthorized();
    }
}
