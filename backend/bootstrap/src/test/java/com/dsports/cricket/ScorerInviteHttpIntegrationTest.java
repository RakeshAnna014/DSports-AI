package com.dsports.cricket;

import com.dsports.DSportsApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Scorer invite links over real HTTP on the whole application with a throwaway PostgreSQL: the secret is shown once and only its hash is stored, a link works for exactly one
 * person (also when ten open it at once), expires, can be revoked, and every step is audited. Every refusal looks the same to the caller.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.rate-limit.enabled=false"})
class ScorerInviteHttpIntegrationTest {

    private static final String PASSWORD = "Sup3rSecret!pass";
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getFirstMappedPort() + "/" + POSTGRES.getDatabaseName());
        registry.add("spring.r2dbc.username", POSTGRES::getUsername);
        registry.add("spring.r2dbc.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @Autowired private WebTestClient web;
    @Autowired private DatabaseClient db;

    private record Account(UUID id, String email, String token) {
    }

    private record Resp(int status, Map<String, Object> body, String raw) {
    }

    private Account register(String prefix) {
        var email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        web.post().uri("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD, "firstName", prefix, "lastName", "Tester")).exchange().expectStatus().isCreated();
        @SuppressWarnings("unchecked")
        Map<String, Object> body = web.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD)).exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
        return new Account(UUID.fromString((String) body.get("userId")), email, (String) body.get("accessToken"));
    }

    @SuppressWarnings("unchecked")
    private Resp call(HttpMethod method, Account who, String uri, Object body) {
        var spec = web.method(method).uri(uri).contentType(MediaType.APPLICATION_JSON);
        if (who != null) {
            spec = spec.headers(h -> h.setBearerAuth(who.token()));
        }
        var result = (body == null ? spec.exchange() : spec.bodyValue(body).exchange()).expectBody(String.class).returnResult();
        var raw = result.getResponseBody() == null ? "" : result.getResponseBody();
        Map<String, Object> map = Map.of();
        try {
            if (raw.startsWith("{")) {
                map = new com.fasterxml.jackson.databind.ObjectMapper().readValue(raw, Map.class);
            }
        } catch (Exception e) {
            // not JSON: the raw text is kept
        }
        return new Resp(result.getStatus().value(), map, raw);
    }

    private Resp post(Account who, String uri, Object body) {
        return call(HttpMethod.POST, who, uri, body);
    }

    private String match(Account owner) {
        var lions = post(owner, "/api/v1/teams", Map.of("name", "Lions " + UUID.randomUUID().toString().substring(0, 6)));
        var tigers = post(owner, "/api/v1/teams", Map.of("name", "Tigers " + UUID.randomUUID().toString().substring(0, 6)));
        var m = post(owner, "/api/v1/matches", Map.of("teamAId", lions.body().get("id"), "teamBId", tigers.body().get("id"), "overs", 2, "ballType", "TENNIS"));
        assertThat(m.status()).isEqualTo(201);
        return (String) m.body().get("id");
    }

    private String invite(Account owner, String matchId) {
        var r = post(owner, "/api/v1/matches/" + matchId + "/scorer-invites", null);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.body().get("token");
    }

    private String hashOf(String token) {
        return db.sql("SELECT token_hash FROM scorer_invites ORDER BY created_at DESC LIMIT 1").map((r, m) -> r.get("token_hash", String.class)).one().block();
    }

    @Test
    void theSecretIsShownOnceAndOnlyItsHashIsKeptAndTheCreatorSeesNoSecretLater() {
        var owner = register("owner");
        var matchId = match(owner);
        var created = post(owner, "/api/v1/matches/" + matchId + "/scorer-invites", null);
        assertThat(created.status()).isEqualTo(201);
        var token = (String) created.body().get("token");
        assertThat(token).hasSizeGreaterThanOrEqualTo(40).matches("[A-Za-z0-9_-]+");
        assertThat(Instant.parse((String) created.body().get("expiresAt"))).isBetween(Instant.now().plusSeconds(47 * 3600), Instant.now().plusSeconds(49 * 3600));

        var stored = hashOf(token);
        assertThat(stored).hasSize(64).doesNotContain(token);
        var list = post(owner, "/api/v1/matches/" + matchId + "/scorer-invites", null);          // another one, to have two
        assertThat(list.status()).isEqualTo(201);
        var listed = call(HttpMethod.GET, owner, "/api/v1/matches/" + matchId + "/scorer-invites", null);
        assertThat(listed.status()).isEqualTo(200);
        assertThat(listed.raw()).doesNotContain(token).doesNotContain("token").contains("ACTIVE");
        var audit = call(HttpMethod.GET, owner, "/api/v1/matches/" + matchId + "/scorer-invites/audit", null);
        assertThat(audit.raw()).doesNotContain(token).contains("CREATED");
        assertThat(db.sql("SELECT count(*) AS n FROM scorer_invite_audit WHERE detail LIKE :t").bind("t", "%" + token + "%").map((r, m) -> r.get("n", Long.class)).one().block()).isZero();
    }

    @Test
    void aSignedInPersonBecomesAScorerExactlyOnceAndEveryOtherAttemptIsTheSameGone() {
        var owner = register("owner");
        var friend = register("friend");
        var late = register("late");
        var matchId = match(owner);
        var token = invite(owner, matchId);

        // Before: the friend can neither see the match nor score it.
        assertThat(call(HttpMethod.GET, friend, "/api/v1/matches/" + matchId, null).status()).isEqualTo(404);
        assertThat(post(friend, "/api/v1/matches/" + matchId + "/toss", Map.of("winnerTeamId", UUID.randomUUID().toString(), "decision", "BAT")).status()).isIn(403, 404, 400, 409, 422);

        assertThat(post(null, "/api/v1/scorer-invites/redeem", Map.of("token", token)).status()).isEqualTo(401);       // a sign-in is required
        var redeemed = post(friend, "/api/v1/scorer-invites/redeem", Map.of("token", token));
        assertThat(redeemed.status()).as(redeemed.raw()).isEqualTo(200);
        assertThat(redeemed.body()).containsEntry("matchId", matchId).containsKey("teamA").containsKey("teamB");
        assertThat(call(HttpMethod.GET, friend, "/api/v1/matches/" + matchId, null).status()).isEqualTo(200);         // now a scorer: sees the match

        var again = post(late, "/api/v1/scorer-invites/redeem", Map.of("token", token));
        assertThat(again.status()).isEqualTo(410);
        assertThat(again.body().get("message")).isEqualTo("This invite link is no longer valid. Ask for a new one.");
        assertThat(call(HttpMethod.GET, late, "/api/v1/matches/" + matchId, null).status()).isEqualTo(404);           // the second person got nothing

        // The same answer for a link that never existed, so nothing can be learned about which links are real.
        var invented = post(late, "/api/v1/scorer-invites/redeem", Map.of("token", "A".repeat(43)));
        assertThat(invented.status()).isEqualTo(410);
        assertThat(invented.body().get("message")).isEqualTo(again.body().get("message"));
        assertThat(post(late, "/api/v1/scorer-invites/redeem", Map.of("token", "short")).status()).isEqualTo(400);
        assertThat(post(late, "/api/v1/scorer-invites/redeem", Map.of()).status()).isEqualTo(400);

        var statuses = call(HttpMethod.GET, owner, "/api/v1/matches/" + matchId + "/scorer-invites", null).raw();
        assertThat(statuses).contains("USED");
        var actions = db.sql("SELECT action FROM scorer_invite_audit WHERE match_id = :m ORDER BY id").bind("m", UUID.fromString(matchId)).map((r, m) -> r.get("action", String.class)).all().collectList().block();
        assertThat(actions).containsExactly("CREATED", "REDEEMED", "REFUSED");
    }

    @Test
    void tenPeopleOpeningTheSameLinkAtTheSameMomentLetExactlyOneIn() {
        var owner = register("owner");
        var matchId = match(owner);
        var token = invite(owner, matchId);
        var people = new ArrayList<Account>();
        for (int i = 0; i < 10; i++) {
            people.add(register("racer" + i));
        }
        var results = Flux.fromIterable(people).flatMap(p -> reactor.core.publisher.Mono.fromCallable(() -> post(p, "/api/v1/scorer-invites/redeem", Map.of("token", token)).status())
            .subscribeOn(Schedulers.boundedElastic()), 10).collectList().block();
        assertThat(results.stream().filter(s -> s == 200).count()).isEqualTo(1);
        assertThat(results.stream().filter(s -> s == 410).count()).isEqualTo(9);
        var used = db.sql("SELECT count(*) AS n FROM scorer_invites WHERE match_id = :m AND status = 'USED'").bind("m", UUID.fromString(matchId)).map((r, m) -> r.get("n", Long.class)).one().block();
        assertThat(used).isEqualTo(1);
    }

    @Test
    void anExpiredLinkAndARevokedLinkAreRefusedAndOnlyTheCreatorMayManageLinks() {
        var owner = register("owner");
        var friend = register("friend");
        var stranger = register("stranger");
        var matchId = match(owner);

        // Expired: the clock of the stored row is moved back (the table only allows an expiry after the creation).
        var expired = invite(owner, matchId);
        db.sql("UPDATE scorer_invites SET created_at = now() - interval '3 days', expires_at = now() - interval '1 day' WHERE match_id = :m").bind("m", UUID.fromString(matchId)).fetch().rowsUpdated().block();
        assertThat(post(friend, "/api/v1/scorer-invites/redeem", Map.of("token", expired)).status()).isEqualTo(410);
        assertThat(call(HttpMethod.GET, owner, "/api/v1/matches/" + matchId + "/scorer-invites", null).raw()).contains("EXPIRED");

        // Revoked.
        var revoked = invite(owner, matchId);
        var listed = call(HttpMethod.GET, owner, "/api/v1/matches/" + matchId + "/scorer-invites", null).raw();
        var inviteId = db.sql("SELECT id FROM scorer_invites WHERE match_id = :m AND status = 'ACTIVE' AND expires_at > now()").bind("m", UUID.fromString(matchId)).map((r, m) -> r.get("id", UUID.class)).one().block();
        assertThat(listed).contains("ACTIVE");
        assertThat(call(HttpMethod.DELETE, friend, "/api/v1/matches/" + matchId + "/scorer-invites/" + inviteId, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, owner, "/api/v1/matches/" + matchId + "/scorer-invites/" + inviteId, null).status()).isEqualTo(200);
        assertThat(call(HttpMethod.DELETE, owner, "/api/v1/matches/" + matchId + "/scorer-invites/" + inviteId, null).status()).isEqualTo(410);      // already revoked
        assertThat(post(friend, "/api/v1/scorer-invites/redeem", Map.of("token", revoked)).status()).isEqualTo(410);
        assertThat(call(HttpMethod.GET, friend, "/api/v1/matches/" + matchId, null).status()).isEqualTo(404);

        // Strangers cannot make, list, revoke or read the audit of a match they cannot see; nobody signed out can either.
        for (var who : new Account[] {stranger, friend}) {
            assertThat(post(who, "/api/v1/matches/" + matchId + "/scorer-invites", null).status()).isEqualTo(404);
            assertThat(call(HttpMethod.GET, who, "/api/v1/matches/" + matchId + "/scorer-invites", null).status()).isEqualTo(404);
            assertThat(call(HttpMethod.GET, who, "/api/v1/matches/" + matchId + "/scorer-invites/audit", null).status()).isEqualTo(404);
        }
        assertThat(post(null, "/api/v1/matches/" + matchId + "/scorer-invites", null).status()).isEqualTo(401);
        assertThat(call(HttpMethod.GET, null, "/api/v1/matches/" + matchId + "/scorer-invites", null).status()).isEqualTo(401);
        var actions = db.sql("SELECT action FROM scorer_invite_audit WHERE match_id = :m ORDER BY id").bind("m", UUID.fromString(matchId)).map((r, m) -> r.get("action", String.class)).all().collectList().block();
        assertThat(actions).contains("CREATED", "REVOKED", "REFUSED");
    }

    @Test
    void aScorerCannotMakeLinksAndAPersonWhoCanAlreadyScoreKeepsTheLinkForSomeoneElse() {
        var owner = register("owner");
        var friend = register("friend");
        var other = register("other");
        var matchId = match(owner);
        var first = invite(owner, matchId);
        assertThat(post(friend, "/api/v1/scorer-invites/redeem", Map.of("token", first)).status()).isEqualTo(200);
        assertThat(post(friend, "/api/v1/matches/" + matchId + "/scorer-invites", null).status()).isEqualTo(403);      // a scorer may not hand out the right

        var second = invite(owner, matchId);
        assertThat(post(friend, "/api/v1/scorer-invites/redeem", Map.of("token", second)).status()).isEqualTo(409);    // already a scorer: the link is not spent
        assertThat(post(owner, "/api/v1/scorer-invites/redeem", Map.of("token", second)).status()).isEqualTo(409);     // nor on the creator
        assertThat(post(other, "/api/v1/scorer-invites/redeem", Map.of("token", second)).status()).isEqualTo(200);     // someone else still can use it
    }

    @Test
    void atMostFiveLinksWaitAtOnceAndAFinishedMatchGetsNone() {
        var owner = register("owner");
        var matchId = match(owner);
        for (int i = 0; i < 5; i++) {
            invite(owner, matchId);
        }
        var sixth = post(owner, "/api/v1/matches/" + matchId + "/scorer-invites", null);
        assertThat(sixth.status()).isEqualTo(400);
        assertThat(sixth.raw()).contains("Revoke one first");

        var finished = match(owner);
        db.sql("UPDATE matches SET status = 'ABANDONED' WHERE id = :m").bind("m", UUID.fromString(finished)).fetch().rowsUpdated().block();
        assertThat(post(owner, "/api/v1/matches/" + finished + "/scorer-invites", null).status()).isEqualTo(409);
        assertThat(db.sql("SELECT count(*) AS n FROM scorer_invites WHERE match_id = :m").bind("m", UUID.fromString(finished)).map((r, m) -> r.get("n", Long.class)).one().block()).isZero();
    }
}
