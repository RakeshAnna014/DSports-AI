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

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Community over real HTTP on the whole application with a throwaway PostgreSQL: posts (public browsing, limits, no contact details), one short response per person that only the
 * author can read, reports that hide a post, admin moderation, follows and the feed.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.rate-limit.enabled=false"})
class CommunityHttpIntegrationTest {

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
        return login(email);
    }

    private Account login(String email) {
        @SuppressWarnings("unchecked")
        Map<String, Object> body = web.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", email, "password", PASSWORD)).exchange().expectStatus().isOk().expectBody(Map.class).returnResult().getResponseBody();
        return new Account(UUID.fromString((String) body.get("userId")), email, (String) body.get("accessToken"));
    }

    private Account administrator() {
        var account = register("admin");
        db.sql("INSERT INTO customer_roles (customer_id, role) VALUES (:id, 'ADMIN')").bind("id", account.id()).fetch().rowsUpdated().block();
        return login(account.email());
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

    private Resp get(Account who, String uri) {
        return call(HttpMethod.GET, who, uri, null);
    }

    private Resp post(Account who, String uri, Object body) {
        return call(HttpMethod.POST, who, uri, body);
    }

    private static String city() {
        return "Pune" + "abcdefghij".charAt((int) (Math.random() * 10)) + "ville";
    }

    private Map<String, Object> postBody(String city, String note) {
        var m = new java.util.HashMap<String, Object>();
        m.put("kind", "OPPONENT");
        m.put("sport", "Cricket");
        m.put("city", city);
        m.put("playDate", LocalDate.now(ZoneOffset.UTC).plusDays(3).toString());
        m.put("authorName", "Asha Rao");
        if (note != null) {
            m.put("note", note);
        }
        return m;
    }

    private String create(Account who, String city, String note) {
        var r = post(who, "/api/v1/community/posts", postBody(city, note));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.body().get("id");
    }

    private int listed(Account who, String city, String id) {
        var r = get(who, "/api/v1/community/posts?city=" + city);
        return r.raw().contains(id) ? 1 : 0;
    }

    @Test
    void anyoneCanBrowseButNeedsAnAccountToPostAndPostsHaveNoAuthorIdOrContactDetails() {
        var author = register("author");
        var city = "Nagpur" + UUID.randomUUID().toString().substring(0, 4).replaceAll("[0-9]", "x");
        var id = create(author, city, "Friendly 20 over match, bring your own kit");

        var anonymous = get(null, "/api/v1/community/posts?city=" + city);
        assertThat(anonymous.status()).isEqualTo(200);
        assertThat(anonymous.raw()).contains(id).contains("Asha Rao").doesNotContain(author.id().toString()).doesNotContain("authorId");
        assertThat(get(null, "/api/v1/community/posts?city=" + city + "&kind=UMPIRE").raw()).doesNotContain(id);
        assertThat(post(null, "/api/v1/community/posts", postBody(city, null)).status()).isEqualTo(401);

        for (var bad : List.of("Call me on 98765 43210", "see www.example.org", "mail me a@b.co", "https://x.y/z", "9-8-7-6-5-4-3")) {
            assertThat(post(author, "/api/v1/community/posts", postBody(city, bad)).status()).as(bad).isEqualTo(400);
        }
        var past = postBody(city, null);
        past.put("playDate", LocalDate.now(ZoneOffset.UTC).minusDays(5).toString());
        assertThat(post(author, "/api/v1/community/posts", past).status()).isEqualTo(400);
        var far = postBody(city, null);
        far.put("playDate", LocalDate.now(ZoneOffset.UTC).plusDays(120).toString());
        assertThat(post(author, "/api/v1/community/posts", far).status()).isEqualTo(400);
    }

    @Test
    void aPersonCanHaveFiveOpenPostsAndClosingOneFreesASlotAndOnlyTheAuthorCanClose() {
        var author = register("limit");
        var other = register("other");
        var first = create(author, "Goa", null);
        for (int i = 0; i < 4; i++) {
            create(author, "Goa", null);
        }
        assertThat(post(author, "/api/v1/community/posts", postBody("Goa", null)).status()).isEqualTo(429);
        assertThat(call(HttpMethod.DELETE, other, "/api/v1/community/posts/" + first, null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, author, "/api/v1/community/posts/" + first, null).status()).isEqualTo(200);
        assertThat(call(HttpMethod.DELETE, author, "/api/v1/community/posts/" + first, null).status()).isEqualTo(409);
        assertThat(listed(null, "Goa", first)).isZero();
        create(author, "Goa", null);
    }

    @Test
    void aResponseIsOneShortNoteSeenOnlyByTheAuthorAndOnlyOnce() {
        var author = register("poster");
        var fan = register("fan");
        var stranger = register("stranger");
        var id = create(author, "Kochi", null);

        assertThat(post(fan, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Ben Roy", "message", "I can bowl, free after 4pm")).status()).isEqualTo(204);
        assertThat(post(fan, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Ben Roy", "message", "again")).status()).isEqualTo(409);
        assertThat(post(author, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Asha Rao")).status()).isEqualTo(400);
        assertThat(post(stranger, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Dev Nair", "message", "call 9876543210")).status()).isEqualTo(400);
        assertThat(post(null, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Dev Nair")).status()).isEqualTo(401);

        var mine = get(author, "/api/v1/community/posts/mine");
        assertThat(mine.raw()).contains("Ben Roy").contains("I can bowl, free after 4pm");
        var publicView = get(null, "/api/v1/community/posts?city=Kochi").raw();
        assertThat(publicView).contains(id).doesNotContain("Ben Roy").doesNotContain("I can bowl");
        assertThat(get(stranger, "/api/v1/community/posts/mine").raw()).doesNotContain("Ben Roy");

        call(HttpMethod.DELETE, author, "/api/v1/community/posts/" + id, null);
        assertThat(post(stranger, "/api/v1/community/posts/" + id + "/respond", Map.of("name", "Dev Nair")).status()).isEqualTo(404);
    }

    @Test
    void threeDifferentReportsHideAPostAndAnAdminCanRestoreOrHideAnyPost() {
        var author = register("reported");
        var admin = administrator();
        var city = "Indore";
        var id = create(author, city, null);
        var reporters = List.of(register("r1"), register("r2"), register("r3"));

        assertThat(post(author, "/api/v1/community/posts/" + id + "/report", Map.of("reason", "SPAM")).status()).isEqualTo(400);
        assertThat(post(reporters.get(0), "/api/v1/community/posts/" + id + "/report", Map.of("reason", "SPAM", "detail", "advert")).status()).isEqualTo(204);
        assertThat(post(reporters.get(0), "/api/v1/community/posts/" + id + "/report", Map.of("reason", "ABUSE")).status()).isEqualTo(409);
        assertThat(listed(null, city, id)).isEqualTo(1);
        post(reporters.get(1), "/api/v1/community/posts/" + id + "/report", Map.of("reason", "ABUSE"));
        assertThat(listed(null, city, id)).isEqualTo(1);
        post(reporters.get(2), "/api/v1/community/posts/" + id + "/report", Map.of("reason", "OTHER"));
        assertThat(listed(null, city, id)).as("hidden after three reporters").isZero();

        assertThat(get(author, "/api/v1/community/posts/mine").raw()).contains("HIDDEN");
        assertThat(get(reporters.get(0), "/api/v1/admin/community/reports").status()).isEqualTo(403);
        var queue = get(admin, "/api/v1/admin/community/reports");
        assertThat(queue.status()).isEqualTo(200);
        assertThat(queue.raw()).contains(id).contains("waiting for a person").doesNotContain(reporters.get(0).id().toString());

        assertThat(post(admin, "/api/v1/admin/community/posts/" + id + "/unhide", null).status()).isEqualTo(200);
        assertThat(listed(null, city, id)).isEqualTo(1);
        assertThat(post(admin, "/api/v1/admin/community/posts/" + id + "/hide", Map.of("reason", "x")).status()).isEqualTo(400);
        assertThat(post(admin, "/api/v1/admin/community/posts/" + id + "/hide", Map.of("reason", "Looks like an advert")).status()).isEqualTo(200);
        assertThat(listed(null, city, id)).isZero();
        assertThat(post(reporters.get(0), "/api/v1/admin/community/posts/" + id + "/unhide", null).status()).isEqualTo(403);
    }

    @Test
    void followingATeamShowsItsFinishedMatchesAndFollowingAPublicPlayerShowsTheirPosts() {
        var owner = register("owner");
        var fan = register("follower");
        var lions = post(owner, "/api/v1/teams", Map.of("name", "Lions " + UUID.randomUUID().toString().substring(0, 6)));
        var tigers = post(owner, "/api/v1/teams", Map.of("name", "Tigers " + UUID.randomUUID().toString().substring(0, 6)));
        var lionsId = (String) lions.body().get("id");
        var match = post(owner, "/api/v1/matches", Map.of("teamAId", lionsId, "teamBId", tigers.body().get("id"), "overs", 2, "ballType", "TENNIS"));
        assertThat(match.status()).isEqualTo(201);

        assertThat(post(fan, "/api/v1/community/follows", Map.of("type", "TEAM", "targetId", lionsId)).status()).as("no public match yet").isEqualTo(404);
        db.sql("UPDATE matches SET status = 'ABANDONED' WHERE id = :id").bind("id", UUID.fromString((String) match.body().get("id"))).fetch().rowsUpdated().block();
        assertThat(post(fan, "/api/v1/community/follows", Map.of("type", "TEAM", "targetId", lionsId)).status()).isEqualTo(204);
        assertThat(post(fan, "/api/v1/community/follows", Map.of("type", "TEAM", "targetId", lionsId)).status()).as("following twice is harmless").isEqualTo(204);
        assertThat(get(fan, "/api/v1/community/follows").raw()).contains(lionsId).contains("Lions");
        var feed = get(fan, "/api/v1/community/feed");
        assertThat(feed.status()).isEqualTo(200);
        assertThat(feed.raw()).contains("RESULT").contains("Lions").contains("Tigers");
        assertThat(get(owner, "/api/v1/community/feed").raw()).as("the owner follows nothing").isEqualTo("[]");

        var poster = register("pubplayer");
        var playerId = UUID.randomUUID();
        db.sql("INSERT INTO players (id, name, customer_id, public_profile, created_by, version, created_at, updated_at) VALUES (:id, 'Priya Public', :c, true, :c, 0, now(), now())")
            .bind("id", playerId).bind("c", poster.id()).fetch().rowsUpdated().block();
        var hidden = UUID.randomUUID();
        db.sql("INSERT INTO players (id, name, customer_id, public_profile, created_by, version, created_at, updated_at) VALUES (:id, 'Hidden Hari', :c, false, :c, 0, now(), now())")
            .bind("id", hidden).bind("c", register("hiddenowner").id()).fetch().rowsUpdated().block();
        assertThat(post(fan, "/api/v1/community/follows", Map.of("type", "PLAYER", "targetId", hidden.toString())).status()).as("a hidden profile cannot be followed").isEqualTo(404);
        assertThat(post(fan, "/api/v1/community/follows", Map.of("type", "PLAYER", "targetId", playerId.toString())).status()).isEqualTo(204);
        var postId = create(poster, "Mysuru", "Need a keeper");
        assertThat(get(fan, "/api/v1/community/feed").raw()).contains("POST").contains(postId);

        assertThat(call(HttpMethod.DELETE, fan, "/api/v1/community/follows/PLAYER/" + playerId, null).status()).isEqualTo(204);
        assertThat(get(fan, "/api/v1/community/feed").raw()).doesNotContain(postId);
    }
}
