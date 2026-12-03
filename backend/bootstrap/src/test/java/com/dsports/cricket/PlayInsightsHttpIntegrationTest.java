package com.dsports.cricket;

import com.dsports.DSportsApplication;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cricket facts behind the assistant's tools, over real HTTP with a throwaway PostgreSQL and a real scored match (the hand-scored match of the plan): the match summary facts,
 * the public player search (only players who opted in), a team's record and two teams against each other (only for people who can see a team).
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.rate-limit.enabled=false"})
class PlayInsightsHttpIntegrationTest {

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

    private record Account(UUID id, String email, String token) {
    }

    private record Squad(String teamId, String name, List<String> playerIds) {
    }

    private record Resp(int status, Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        Map<String, Object> map(String key) {
            return (Map<String, Object>) body.get(key);
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list(String key) {
            return (List<Map<String, Object>>) body.get(key);
        }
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
        var result = (body == null ? spec.exchange() : spec.bodyValue(body).exchange()).returnResult(Object.class);
        var raw = result.getResponseBody().blockFirst();
        Map<String, Object> map = raw instanceof Map<?, ?> m ? (Map<String, Object>) m : raw == null ? Map.of() : Map.of("items", raw);
        return new Resp(result.getStatus().value(), map);
    }

    private Resp get(Account who, String uri) {
        return call(HttpMethod.GET, who, uri, null);
    }

    private Resp post(Account who, String uri, Object body) {
        return call(HttpMethod.POST, who, uri, body);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getList(Account who, String uri) {
        var spec = web.get().uri(uri);
        if (who != null) {
            spec = spec.headers(h -> h.setBearerAuth(who.token()));
        }
        return spec.exchange().expectStatus().isOk().expectBodyList(Map.class).returnResult().getResponseBody().stream().map(m -> (Map<String, Object>) m).toList();
    }

    private Squad squad(Account owner, String teamName) {
        var team = post(owner, "/api/v1/teams", Map.of("name", teamName));
        assertThat(team.status()).isEqualTo(201);
        var teamId = (String) team.body().get("id");
        var ids = new ArrayList<String>();
        for (int i = 0; i < 11; i++) {
            var p = post(owner, "/api/v1/players", Map.of("name", teamName + " player " + (i + 1)));
            assertThat(post(owner, "/api/v1/teams/" + teamId + "/members", Map.of("playerId", p.body().get("id"))).status()).isEqualTo(201);
            ids.add((String) p.body().get("id"));
        }
        return new Squad(teamId, teamName, ids);
    }

    private static Map<String, Object> cmd(String type, Object... keyValues) {
        var m = new LinkedHashMap<String, Object>();
        m.put("type", type);
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> delivery(String kind, int runs, String runsType, boolean boundary, Map<String, Object> dismissal) {
        var d = new LinkedHashMap<String, Object>();
        d.put("kind", kind);
        d.put("runs", runs);
        if (runsType != null) {
            d.put("runsType", runsType);
        }
        d.put("boundary", boundary);
        if (dismissal != null) {
            d.put("dismissal", dismissal);
        }
        return d;
    }

    private static Map<String, Object> ball(String kind, int runs, String runsType) {
        return cmd("DELIVER", "delivery", delivery(kind, runs, runsType, false, null));
    }

    private static Map<String, Object> dot() {
        return ball("NORMAL", 0, "BAT");
    }

    private static List<Map<String, Object>> goldenMatch(Squad first, Squad second) {
        IntFunction<String> l = n -> first.playerIds().get(n - 1);
        IntFunction<String> t = n -> second.playerIds().get(n - 1);
        return List.of(
            cmd("START_INNINGS", "striker", l.apply(1), "nonStriker", l.apply(2), "bowler", t.apply(1)),
            ball("WIDE", 0, null), ball("NORMAL", 1, "BAT"), cmd("DELIVER", "delivery", delivery("NO_BALL", 4, "BAT", true, null)), ball("NORMAL", 2, "BAT"), ball("NORMAL", 1, "BYE"),
            cmd("DELIVER", "delivery", delivery("NORMAL", 1, "BAT", false, Map.of("type", "RUN_OUT", "batterOut", l.apply(1), "end", "BATTING_END", "fielderId", t.apply(3)))),
            cmd("SELECT_BATTER", "batterId", l.apply(3)),
            cmd("DELIVER", "delivery", delivery("NORMAL", 0, "BAT", false, Map.of("type", "BOWLED"))),
            cmd("SELECT_BATTER", "batterId", l.apply(4)),
            dot(), cmd("SELECT_BOWLER", "bowlerId", t.apply(2)), ball("NORMAL", 1, "BAT"), ball("NORMAL", 2, "BAT"),
            cmd("RETIRE_BATTER", "batterId", l.apply(4), "retirement", "HURT"), cmd("SELECT_BATTER", "batterId", l.apply(5)), cmd("CHANGE_BOWLER", "bowlerId", t.apply(3)),
            dot(), ball("NORMAL", 1, "BAT"), cmd("DELIVER", "delivery", delivery("NORMAL", 6, "BAT", true, null)), ball("NORMAL", 1, "BAT"),
            cmd("START_INNINGS", "striker", t.apply(1), "nonStriker", t.apply(2), "bowler", l.apply(1)),
            cmd("DELIVER", "delivery", delivery("NORMAL", 6, "BAT", true, null)), cmd("DELIVER", "delivery", delivery("NORMAL", 4, "BAT", true, null)),
            ball("NORMAL", 1, "BAT"), ball("NORMAL", 1, "BAT"), cmd("DELIVER", "delivery", delivery("NORMAL", 6, "BAT", true, null)), dot(),
            cmd("SELECT_BOWLER", "bowlerId", l.apply(2)),
            ball("WIDE", 0, null), ball("NORMAL", 1, "BAT"), dot(), dot(), dot(), dot(), ball("NORMAL", 3, "BAT"));
    }

    private record Played(Account organiser, Squad lions, Squad tigers, String matchId) {
    }

    /** An organiser with Lions and Tigers and one finished match: Tigers chase 23 and win. */
    private Played playedMatch() {
        var organiser = register("organiser");
        var lions = squad(organiser, "Lions " + UUID.randomUUID().toString().substring(0, 4));
        var tigers = squad(organiser, "Tigers " + UUID.randomUUID().toString().substring(0, 4));
        var match = post(organiser, "/api/v1/matches", Map.of("teamAId", lions.teamId(), "teamBId", tigers.teamId(), "overs", 2, "ballType", "TENNIS"));
        assertThat(match.status()).isEqualTo(201);
        var matchId = (String) match.body().get("id");
        assertThat(post(organiser, "/api/v1/matches/" + matchId + "/toss", Map.of("winnerTeamId", lions.teamId(), "decision", "BAT")).status()).isEqualTo(200);
        for (var s : List.of(lions, tigers)) {
            assertThat(call(HttpMethod.PUT, organiser, "/api/v1/matches/" + matchId + "/playing-xi", Map.of("teamId", s.teamId(), "playerIds", s.playerIds())).status()).isEqualTo(200);
        }
        var commands = goldenMatch(lions, tigers);
        for (int i = 0; i < commands.size(); i++) {
            assertThat(post(organiser, "/api/v1/matches/" + matchId + "/scoring/commands", Map.of("clientEventId", UUID.randomUUID().toString(), "expectedSeq", i, "command", commands.get(i))).status()).isEqualTo(200);
        }
        return new Played(organiser, lions, tigers, matchId);
    }

    @Test
    void theSummaryFactsOfAStartedMatchAreWorkedOutInCodeAndNeedNoSignIn() {
        var played = playedMatch();
        var facts = get(null, "/api/v1/matches/" + played.matchId() + "/summary-facts");
        assertThat(facts.status()).isEqualTo(200);
        assertThat(facts.body()).containsEntry("status", "COMPLETED");
        assertThat(String.valueOf(facts.body().get("resultText"))).matches("Tigers [0-9a-f]{4} won by 10 wickets \\(0 balls left\\)");
        assertThat(String.valueOf(facts.body().get("winner"))).startsWith("Tigers");
        var innings = facts.list("innings");
        assertThat(innings).hasSize(2);
        assertThat(innings.get(0)).containsEntry("runs", 22).containsEntry("wickets", 2);
        assertThat(innings.get(1)).containsEntry("runs", 23);
        var batters = facts.list("topBatters");
        assertThat(batters).hasSizeBetween(1, 3);
        var runs = batters.stream().map(b -> (Integer) b.get("runs")).toList();
        assertThat(runs).isSortedAccordingTo(java.util.Comparator.reverseOrder());
        assertThat(facts.list("topBowlers")).isNotEmpty();
        assertThat(facts.map("bestPartnership")).containsKey("runs");
        assertThat(facts.map("turningPoint")).containsKeys("innings", "over", "runs", "wickets");
        // nothing but names and numbers
        assertThat(facts.body().toString()).doesNotContain("@").doesNotContain("email").doesNotContain("phone");
        // a match that has not started is not found, exactly like a missing one
        var fresh = register("fresh");
        var a = squad(fresh, "A " + UUID.randomUUID().toString().substring(0, 4));
        var b = squad(fresh, "B " + UUID.randomUUID().toString().substring(0, 4));
        var notStarted = post(fresh, "/api/v1/matches", Map.of("teamAId", a.teamId(), "teamBId", b.teamId(), "overs", 2, "ballType", "TENNIS")).body().get("id");
        assertThat(get(null, "/api/v1/matches/" + notStarted + "/summary-facts").status()).isEqualTo(404);
        assertThat(get(null, "/api/v1/matches/" + UUID.randomUUID() + "/summary-facts").status()).isEqualTo(404);
    }

    @Test
    void onlyPlayersWhoOptedInAreFoundByNameAndAGuestProfileNeverIs() {
        var owner = register("owner");
        var unique = "Zq" + UUID.randomUUID().toString().substring(0, 6).replace("-", "");
        var own = post(owner, "/api/v1/players/me", Map.of("name", "Star " + unique));
        assertThat(own.status()).isIn(200, 201);
        var guest = post(owner, "/api/v1/players", Map.of("name", "Guest " + unique));
        assertThat(guest.status()).isEqualTo(201);

        var found = getList(null, "/api/v1/public/players?name=" + unique.toLowerCase());
        assertThat(found).hasSize(1);
        assertThat(found.get(0)).containsEntry("id", own.body().get("id")).containsEntry("name", "Star " + unique).hasSize(2);        // id and name, nothing more

        assertThat(call(HttpMethod.PUT, owner, "/api/v1/players/me/public-profile", Map.of("visible", false)).status()).isEqualTo(200);
        assertThat(getList(null, "/api/v1/public/players?name=" + unique)).isEmpty();                                                 // hidden: gone
        assertThat(get(null, "/api/v1/public/players?name=ab").status()).isEqualTo(400);
        assertThat(get(null, "/api/v1/public/players?name=" + "x".repeat(41)).status()).isEqualTo(400);
        assertThat(getList(null, "/api/v1/public/players?name=%25%25%25")).isEmpty();                                                 // a wildcard is just text
    }

    @Test
    void aTeamsRecordAndTwoTeamsAgainstEachOtherAreForPeopleWhoCanSeeThem() {
        var played = playedMatch();
        var organiser = played.organiser();
        var stranger = register("stranger");

        var insights = get(organiser, "/api/v1/teams/" + played.tigers().teamId() + "/insights");
        assertThat(insights.status()).isEqualTo(200);
        assertThat(insights.body()).containsEntry("played", 1).containsEntry("won", 1).containsEntry("lost", 0);
        assertThat(insights.list("recent").get(0)).containsEntry("outcome", "WON");
        assertThat(String.valueOf(insights.list("recent").get(0).get("text"))).contains("won by 10 wickets");
        assertThat(insights.map("topRunScorer")).containsKeys("name", "value");
        var lions = get(organiser, "/api/v1/teams/" + played.lions().teamId() + "/insights");
        assertThat(lions.body()).containsEntry("played", 1).containsEntry("won", 0).containsEntry("lost", 1);
        assertThat(lions.list("recent").get(0)).containsEntry("outcome", "LOST");

        var h2h = get(organiser, "/api/v1/teams/" + played.lions().teamId() + "/head-to-head/" + played.tigers().teamId());
        assertThat(h2h.status()).isEqualTo(200);
        assertThat(h2h.body()).containsEntry("played", 1).containsEntry("teamAWins", 0).containsEntry("teamBWins", 1).containsEntry("ties", 0).containsEntry("noResults", 0);
        assertThat(String.valueOf(h2h.list("meetings").get(0).get("winner"))).startsWith("Tigers");

        assertThat(get(stranger, "/api/v1/teams/" + played.tigers().teamId() + "/insights").status()).isEqualTo(404);
        assertThat(get(stranger, "/api/v1/teams/" + played.lions().teamId() + "/head-to-head/" + played.tigers().teamId()).status()).isEqualTo(404);
        assertThat(get(null, "/api/v1/teams/" + played.tigers().teamId() + "/insights").status()).isEqualTo(401);
        assertThat(get(organiser, "/api/v1/teams/" + played.lions().teamId() + "/head-to-head/" + played.lions().teamId()).status()).isEqualTo(409);
        assertThat(get(organiser, "/api/v1/teams/" + UUID.randomUUID() + "/insights").status()).isEqualTo(404);
        // a team with no finished match has a zero record, not an error
        var fresh = squad(organiser, "Fresh " + UUID.randomUUID().toString().substring(0, 4));
        assertThat(get(organiser, "/api/v1/teams/" + fresh.teamId() + "/insights").body()).containsEntry("played", 0);
    }
}
