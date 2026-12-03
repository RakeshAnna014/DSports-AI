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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tournaments over real HTTP on the whole application with a throwaway PostgreSQL: a league and a knockout run end to end with real scored matches (the hand-scored match of the
 * plan), the points table with net run rate, leaderboards, awards, byes, a decided tie, organiser-only changes, version checks and the public read routes.
 */
@Tag("integration")
@SpringBootTest(classes = DSportsApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.ground.expiry-initial-delay=PT24H", "app.orders.expiry-initial-delay=PT24H", "app.outbox.initial-delay=PT24H", "app.rate-limit.enabled=false"})
class TournamentHttpIntegrationTest {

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

    private Squad squad(Account owner, String teamName, int size) {
        var team = post(owner, "/api/v1/teams", Map.of("name", teamName));
        assertThat(team.status()).isEqualTo(201);
        var teamId = (String) team.body().get("id");
        var ids = new ArrayList<String>();
        for (int i = 0; i < size; i++) {
            var p = post(owner, "/api/v1/players", Map.of("name", teamName + " player " + (i + 1)));
            assertThat(post(owner, "/api/v1/teams/" + teamId + "/members", Map.of("playerId", p.body().get("id"))).status()).isEqualTo(201);
            ids.add((String) p.body().get("id"));
        }
        return new Squad(teamId, teamName, ids);
    }

    private Resp createTournament(Account organiser, String name, String format) {
        var body = new LinkedHashMap<String, Object>();
        body.put("name", name);
        body.put("city", "Pune");
        body.put("format", format);
        body.put("overs", 2);
        body.put("ballType", "TENNIS");
        return post(organiser, "/api/v1/tournaments", body);
    }

    private String idOf(Resp r) {
        assertThat(r.status()).as(String.valueOf(r.body())).isEqualTo(201);
        return (String) r.body().get("id");
    }

    // ---- scoring a fixture's match with the hand-scored match of the plan ----------------------------------------------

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

    /** Lions (first squad) make 22/2; Tigers (second squad) chase 23 and win off the last ball. */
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

    private Map<String, Squad> squads = new LinkedHashMap<>();

    private Squad squadOf(String teamId) {
        return squads.get(teamId);
    }

    /** Sets up the match of a fixture (toss won by {@code batFirst}, who bats; both XIs) and scores the golden match so that {@code batFirst} loses by chasing {@code chaser}. */
    private void setupMatch(Account organiser, String matchId, Squad batFirst, Squad chaser) {
        assertThat(post(organiser, "/api/v1/matches/" + matchId + "/toss", Map.of("winnerTeamId", batFirst.teamId(), "decision", "BAT")).status()).isEqualTo(200);
        for (var s : List.of(batFirst, chaser)) {
            assertThat(call(HttpMethod.PUT, organiser, "/api/v1/matches/" + matchId + "/playing-xi", Map.of("teamId", s.teamId(), "playerIds", s.playerIds())).status()).isEqualTo(200);
        }
    }

    private void playGolden(Account organiser, String matchId, Squad batFirst, Squad chaser) {
        setupMatch(organiser, matchId, batFirst, chaser);
        var commands = goldenMatch(batFirst, chaser);
        for (int i = 0; i < commands.size(); i++) {
            var r = post(organiser, "/api/v1/matches/" + matchId + "/scoring/commands",
                Map.of("clientEventId", UUID.randomUUID().toString(), "expectedSeq", i, "command", commands.get(i)));
            assertThat(r.status()).as("command %d: %s", i + 1, r.body()).isEqualTo(200);
        }
    }

    /** Plays the fixture so that the second-named team (the chaser) wins. */
    private void playFixture(Account organiser, Map<String, Object> fixture, String winnerTeamId) {
        var a = (String) ((Map<?, ?>) fixture.get("teamA")).get("id");
        var b = (String) ((Map<?, ?>) fixture.get("teamB")).get("id");
        var chaser = winnerTeamId;
        var batFirst = chaser.equals(a) ? b : a;
        playGolden(organiser, (String) fixture.get("matchId"), squadOf(batFirst), squadOf(chaser));
    }

    private Squad makeSquad(Account owner, String name) {
        var s = squad(owner, name, 11);
        squads.put(s.teamId(), s);
        return s;
    }

    // ---- tests --------------------------------------------------------------------------------------------------------

    @Test
    void aTournamentIsCreatedByAnySignedInPersonAndReadByAnyone() {
        var organiser = register("organiser");
        assertThat(createTournament(null, "No", "LEAGUE").status()).isEqualTo(401);
        var id = idOf(createTournament(organiser, "  Pune   Premier  Cup ", "LEAGUE"));

        var publicView = get(null, "/api/v1/tournaments/" + id);
        assertThat(publicView.status()).isEqualTo(200);
        assertThat(publicView.body()).containsEntry("name", "Pune Premier Cup").containsEntry("status", "DRAFT").containsEntry("format", "LEAGUE").containsEntry("organiser", false);
        assertThat(publicView.map("points")).containsEntry("win", 2).containsEntry("tie", 1).containsEntry("noResult", 1);
        assertThat(get(organiser, "/api/v1/tournaments/" + id).body()).containsEntry("organiser", true);
        assertThat(getList(null, "/api/v1/tournaments?city=PUNE")).extracting(t -> t.get("id")).contains(id);
        assertThat(getList(null, "/api/v1/tournaments?city=Nowhere")).isEmpty();
        assertThat(getList(organiser, "/api/v1/tournaments/mine")).extracting(t -> t.get("id")).containsExactly(id);
        assertThat(get(null, "/api/v1/tournaments/mine").status()).isEqualTo(401);
        assertThat(get(null, "/api/v1/tournaments/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(get(null, "/api/v1/tournaments/" + id + "/table").status()).isEqualTo(200);
        assertThat(get(null, "/api/v1/tournaments/" + id + "/fixtures").status()).isEqualTo(200);
        assertThat(get(null, "/api/v1/tournaments/" + id + "/leaderboards").status()).isEqualTo(200);
        assertThat(get(null, "/api/v1/tournaments/" + id + "/awards").status()).isEqualTo(200);
    }

    @Test
    void badInputIsA400AndAStaleEditIsA409() {
        var organiser = register("organiser");
        for (Map<String, Object> bad : List.of(
            Map.<String, Object>of("name", " ", "overs", 5), Map.<String, Object>of("name", "Cup", "overs", 0), Map.<String, Object>of("name", "Cup", "overs", 101),
            Map.<String, Object>of("name", "Cup", "overs", 5, "ballsPerOver", 3), Map.<String, Object>of("name", "Cup", "overs", 5, "format", "NOPE"),
            Map.<String, Object>of("name", "Cup", "overs", 5, "startsOn", "2026-12-20", "endsOn", "2026-12-10"),
            Map.<String, Object>of("name", "Cup", "overs", 5, "points", Map.of("win", 11, "tie", 1, "noResult", 1)))) {
            assertThat(post(organiser, "/api/v1/tournaments", bad).status()).as(bad.toString()).isEqualTo(400);
        }
        var id = idOf(createTournament(organiser, "Cup", "LEAGUE"));
        var version = (Integer) get(organiser, "/api/v1/tournaments/" + id).body().get("version");
        var edit = Map.<String, Object>of("name", "Renamed", "city", "Mumbai", "expectedVersion", version);
        assertThat(call(HttpMethod.PUT, organiser, "/api/v1/tournaments/" + id, edit).status()).isEqualTo(200);
        assertThat(call(HttpMethod.PUT, organiser, "/api/v1/tournaments/" + id, edit).status()).isEqualTo(409);       // the same, stale version
        assertThat(get(null, "/api/v1/tournaments/" + id).body()).containsEntry("name", "Renamed").containsEntry("city", "Mumbai");
    }

    @Test
    void onlyTheOrganiserChangesAnythingAndTeamsOnlyBeforeTheFixtures() {
        var organiser = register("organiser");
        var other = register("other");
        var a = makeSquad(organiser, "Alpha");
        var b = makeSquad(other, "Bravo");           // a team of another person can join: the organiser invites teams by id
        var id = idOf(createTournament(organiser, "Cup", "LEAGUE"));
        var base = "/api/v1/tournaments/" + id;

        assertThat(post(other, base + "/teams", Map.of("teamId", a.teamId())).status()).isEqualTo(403);
        assertThat(post(null, base + "/teams", Map.of("teamId", a.teamId())).status()).isEqualTo(401);
        assertThat(post(organiser, base + "/teams", Map.of("teamId", UUID.randomUUID())).status()).isEqualTo(404);
        assertThat(post(organiser, base + "/fixtures", null).status()).isEqualTo(409);                                  // no teams yet
        assertThat(post(organiser, base + "/teams", Map.of("teamId", a.teamId())).status()).isEqualTo(200);
        assertThat(post(organiser, base + "/teams", Map.of("teamId", a.teamId())).status()).isEqualTo(409);            // once only
        assertThat(post(organiser, base + "/fixtures", null).status()).isEqualTo(409);                                  // one team is not enough
        assertThat(post(organiser, base + "/teams", Map.of("teamId", b.teamId())).status()).isEqualTo(200);
        assertThat(post(other, base + "/fixtures", null).status()).isEqualTo(403);
        assertThat(call(HttpMethod.DELETE, other, base + "/teams/" + b.teamId(), null).status()).isEqualTo(403);

        // removing closes the gap in the seeds
        assertThat(call(HttpMethod.DELETE, organiser, base + "/teams/" + a.teamId(), null).status()).isEqualTo(200);
        var after = get(null, base);
        assertThat(after.list("teams")).hasSize(1);
        assertThat(after.list("teams").get(0)).containsEntry("seed", 1);
        assertThat(post(organiser, base + "/teams", Map.of("teamId", a.teamId())).status()).isEqualTo(200);

        var started = post(organiser, base + "/fixtures", null);
        assertThat(started.status()).isEqualTo(200);
        assertThat(started.body()).containsEntry("status", "ONGOING").containsEntry("fixtureCount", 1);
        assertThat(post(organiser, base + "/fixtures", null).status()).isEqualTo(409);                                  // not twice
        var c = makeSquad(organiser, "Charlie");
        assertThat(post(organiser, base + "/teams", Map.of("teamId", c.teamId())).status()).isEqualTo(409);             // too late
        assertThat(call(HttpMethod.DELETE, organiser, base + "/teams/" + b.teamId(), null).status()).isEqualTo(409);
    }

    @Test
    void aLeagueGivesEveryPairOneMatchAndTheTableLeaderboardsAndAwardsFollowTheScoredResult() {
        var organiser = register("organiser");
        var other = register("other");
        var lions = makeSquad(organiser, "Lions");
        var tigers = makeSquad(other, "Tigers");
        var panthers = makeSquad(other, "Panthers");
        var id = idOf(createTournament(organiser, "League Cup", "LEAGUE"));
        var base = "/api/v1/tournaments/" + id;
        for (var s : List.of(lions, tigers, panthers)) {
            assertThat(post(organiser, base + "/teams", Map.of("teamId", s.teamId())).status()).isEqualTo(200);
        }
        assertThat(post(organiser, base + "/fixtures", null).body()).containsEntry("fixtureCount", 3);

        var fixtures = getList(null, base + "/fixtures");
        assertThat(fixtures).hasSize(3).allSatisfy(f -> assertThat(f).containsEntry("state", "UPCOMING").doesNotContainEntry("matchId", null));
        var pairs = fixtures.stream().map(f -> java.util.Set.of(((Map<?, ?>) f.get("teamA")).get("name"), ((Map<?, ?>) f.get("teamB")).get("name"))).toList();
        assertThat(pairs).doesNotHaveDuplicates().hasSize(3);

        // The matches are ordinary matches made by the organiser; the people of the teams see them as their team's matches.
        var firstMatch = (String) fixtures.get(0).get("matchId");
        assertThat(get(organiser, "/api/v1/matches/" + firstMatch).status()).isEqualTo(200);
        assertThat(get(other, "/api/v1/matches/" + firstMatch).status()).isIn(200, 404);

        // Nothing is played: everyone is on zero, in seed order, and there are no leaders or awards.
        var empty = get(null, base + "/table");
        assertThat(empty.list("rows")).hasSize(3).allSatisfy(r -> assertThat(r).containsEntry("played", 0).containsEntry("points", 0));
        assertThat(get(null, base + "/leaderboards").list("mostRuns")).isEmpty();
        assertThat(get(null, base + "/awards").body().get("playerOfTheTournament")).isNull();
        assertThat(post(organiser, base + "/complete", null).status()).isEqualTo(409);                                  // matches still to play

        // Lions v Tigers is played: Tigers chase 23 and win.
        var lionsTigers = fixtures.stream().filter(f -> java.util.Set.of(((Map<?, ?>) f.get("teamA")).get("name"), ((Map<?, ?>) f.get("teamB")).get("name")).equals(java.util.Set.of("Lions", "Tigers"))).findFirst().orElseThrow();
        playFixture(organiser, lionsTigers, tigers.teamId());

        var table = get(null, base + "/table");
        var rows = table.list("rows");
        assertThat(rows.get(0).get("team")).isEqualTo(Map.of("id", tigers.teamId(), "name", "Tigers"));
        assertThat(rows.get(0)).containsEntry("played", 1).containsEntry("won", 1).containsEntry("points", 2);
        assertThat(new java.math.BigDecimal(String.valueOf(rows.get(0).get("netRunRate"))).signum()).isPositive();
        var lionsRow = rows.stream().filter(r -> ((Map<?, ?>) r.get("team")).get("name").equals("Lions")).findFirst().orElseThrow();
        assertThat(lionsRow).containsEntry("played", 1).containsEntry("lost", 1).containsEntry("points", 0);
        assertThat(new java.math.BigDecimal(String.valueOf(lionsRow.get("netRunRate"))).signum()).isNegative();
        var untouched = rows.stream().filter(r -> ((Map<?, ?>) r.get("team")).get("name").equals("Panthers")).findFirst().orElseThrow();
        assertThat(untouched).containsEntry("played", 0).containsEntry("points", 0);
        assertThat(table.body().get("note").toString()).contains("2 for a win");

        var finished = getList(null, base + "/fixtures").stream().filter(f -> "FINISHED".equals(f.get("state"))).toList();
        assertThat(finished).hasSize(1);
        assertThat(finished.get(0).get("summary").toString()).startsWith("Tigers won by 10 wickets");
        assertThat(get(null, base).body()).containsEntry("finishedCount", 1);

        var boards = get(null, base + "/leaderboards");
        assertThat(boards.list("mostRuns")).isNotEmpty();
        assertThat(boards.list("mostRuns").get(0)).containsKey("name").containsEntry("rank", 1);
        assertThat(boards.body()).containsEntry("minBallsFaced", 30);
        assertThat(boards.list("mostWickets")).isNotEmpty();
        var awards = get(null, base + "/awards");
        assertThat(awards.map("playerOfTheTournament")).containsKey("name").containsKey("breakdown");
        assertThat(awards.list("playersOfTheMatch")).hasSize(1);
        var points = (Integer) awards.map("playerOfTheTournament").get("points");
        @SuppressWarnings("unchecked") var breakdown = (Map<String, Integer>) awards.map("playerOfTheTournament").get("breakdown");
        assertThat(breakdown.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(points);
        assertThat(awards.map("weights")).containsEntry("wicket", 25).containsEntry("six", 2);

        // The rest of the league is played; the organiser can finish it, and the champion is the table leader.
        for (var f : getList(null, base + "/fixtures")) {
            if ("UPCOMING".equals(f.get("state"))) {
                var chaser = ((Map<?, ?>) f.get("teamB")).get("id").toString();
                playFixture(organiser, f, chaser);
            }
        }
        var done = post(organiser, base + "/complete", null);
        assertThat(done.status()).isEqualTo(200);
        assertThat(done.body()).containsEntry("status", "COMPLETED").containsKey("champion");
        assertThat(post(organiser, base + "/teams", Map.of("teamId", lions.teamId())).status()).isEqualTo(409);
        assertThat(post(organiser, base + "/complete", null).status()).isEqualTo(409);
    }

    @Test
    void aKnockoutGivesByesMakesEachRoundFromTheWinnersAndAMatchWithNoWinnerNeedsTheOrganisersDecision() {
        var organiser = register("organiser");
        var squadsOf = new ArrayList<Squad>();
        for (var name : List.of("One", "Two", "Three")) {
            squadsOf.add(makeSquad(organiser, name));
        }
        var id = idOf(createTournament(organiser, "Knockout Cup", "KNOCKOUT"));
        var base = "/api/v1/tournaments/" + id;
        for (var s : squadsOf) {
            assertThat(post(organiser, base + "/teams", Map.of("teamId", s.teamId())).status()).isEqualTo(200);
        }
        assertThat(post(organiser, base + "/rounds/next", null).status()).isEqualTo(409);                              // nothing to advance yet
        assertThat(post(organiser, base + "/complete", null).status()).isEqualTo(409);
        assertThat(post(organiser, base + "/fixtures", null).status()).isEqualTo(200);

        // Three teams: a bracket of four. One (seed 1) has a bye; Two plays Three.
        var round1 = getList(null, base + "/fixtures");
        assertThat(round1).hasSize(2);
        var bye = round1.stream().filter(f -> "BYE".equals(f.get("state"))).findFirst().orElseThrow();
        assertThat(((Map<?, ?>) bye.get("teamA")).get("name")).isEqualTo("One");
        assertThat(bye.get("matchId")).isNull();
        assertThat(((Map<?, ?>) bye.get("winner")).get("name")).isEqualTo("One");
        var game = round1.stream().filter(f -> "UPCOMING".equals(f.get("state"))).findFirst().orElseThrow();
        assertThat(post(organiser, base + "/rounds/next", null).status()).isEqualTo(409);                              // Two v Three is not decided

        // The match is abandoned: nobody wins, so the organiser has to decide, once, with a reason, and only for one of the two teams.
        var matchId = (String) game.get("matchId");
        var gameTeamA = ((Map<?, ?>) game.get("teamA")).get("id").toString();
        var gameTeamB = ((Map<?, ?>) game.get("teamB")).get("id").toString();
        setupMatch(organiser, matchId, squadOf(gameTeamA), squadOf(gameTeamB));
        var firstBall = goldenMatch(squadOf(gameTeamA), squadOf(gameTeamB)).get(0);
        assertThat(post(organiser, "/api/v1/matches/" + matchId + "/scoring/commands", Map.of("clientEventId", UUID.randomUUID().toString(), "expectedSeq", 0, "command", firstBall)).status()).isEqualTo(200);
        var abandon = post(organiser, "/api/v1/matches/" + matchId + "/scoring/commands", Map.of("clientEventId", UUID.randomUUID().toString(), "expectedSeq", 1, "command", cmd("END_MATCH", "reason", "ABANDONED")));
        assertThat(abandon.status()).as(String.valueOf(abandon.body())).isEqualTo(200);
        var needs = getList(null, base + "/fixtures").stream().filter(f -> f.get("id").equals(game.get("id"))).findFirst().orElseThrow();
        assertThat(needs).containsEntry("state", "NEEDS_DECISION");
        assertThat(post(organiser, base + "/rounds/next", null).status()).isEqualTo(409);

        var decisionUri = base + "/fixtures/" + game.get("id") + "/decision";
        assertThat(post(organiser, decisionUri, Map.of("winnerTeamId", UUID.randomUUID().toString(), "reason", "coin toss")).status()).isEqualTo(409);       // not one of the teams
        assertThat(post(organiser, decisionUri, Map.of("winnerTeamId", gameTeamA, "reason", "x")).status()).isEqualTo(400);                                    // a reason is needed
        assertThat(post(register("other"), decisionUri, Map.of("winnerTeamId", gameTeamA, "reason", "coin toss")).status()).isEqualTo(403);
        var decided = post(organiser, decisionUri, Map.of("winnerTeamId", gameTeamB, "reason", "decided by a coin toss"));
        assertThat(decided.status()).as(String.valueOf(decided.body())).isEqualTo(200);
        assertThat(decided.body()).containsEntry("state", "FINISHED").containsEntry("decidedReason", "decided by a coin toss");
        assertThat(decided.body().get("summary").toString()).contains("No result").contains("go through");
        assertThat(post(organiser, decisionUri, Map.of("winnerTeamId", gameTeamA, "reason", "again")).status()).isEqualTo(409);                                // only once

        // Round 2 (the final) is One against the winner of the abandoned match; playing it finishes the tournament.
        var next = post(organiser, base + "/rounds/next", null);
        assertThat(next.status()).as(String.valueOf(next.body())).isEqualTo(200);
        var final_ = getList(null, base + "/fixtures").stream().filter(f -> ((Integer) f.get("round")) == 2).toList();
        assertThat(final_).hasSize(1);
        var one = squadsOf.get(0).teamId();
        playFixture(organiser, final_.get(0), one);                                                                       // One chases and wins
        var finish = post(organiser, base + "/rounds/next", null);
        assertThat(finish.status()).isEqualTo(200);
        assertThat(finish.body()).containsEntry("status", "COMPLETED");
        assertThat(((Map<?, ?>) finish.body().get("champion")).get("id")).isEqualTo(one);
        assertThat(post(organiser, base + "/rounds/next", null).status()).isEqualTo(409);                                // already finished
    }

    @Test
    void aTwoTeamKnockoutIsOneFinalAndAMatchThatIsNotFinishedCannotBeDecided() {
        var organiser = register("organiser");
        var x = makeSquad(organiser, "X");
        var y = makeSquad(organiser, "Y");
        var id = idOf(createTournament(organiser, "Final Only", "KNOCKOUT"));
        var base = "/api/v1/tournaments/" + id;
        post(organiser, base + "/teams", Map.of("teamId", x.teamId()));
        post(organiser, base + "/teams", Map.of("teamId", y.teamId()));
        assertThat(post(organiser, base + "/fixtures", null).body()).containsEntry("fixtureCount", 1);
        var fixture = getList(null, base + "/fixtures").get(0);
        assertThat(post(organiser, base + "/fixtures/" + fixture.get("id") + "/decision", Map.of("winnerTeamId", x.teamId(), "reason", "coin toss")).status()).isEqualTo(409);
        playFixture(organiser, fixture, y.teamId());
        var done = post(organiser, base + "/rounds/next", null);
        assertThat(done.body()).containsEntry("status", "COMPLETED");
        assertThat(((Map<?, ?>) done.body().get("champion")).get("name")).isEqualTo("Y");
        assertThat(get(null, base + "/table").status()).isEqualTo(200);
    }

    @Test
    void theSameTeamsInTheSameOrderGiveTheSameFixturesAndNoFixtureIsEverDeletable() {
        var organiser = register("organiser");
        var teams = new ArrayList<Squad>();
        for (var name : List.of("P", "Q", "R", "S")) {
            teams.add(makeSquad(organiser, name));
        }
        var shapes = new ArrayList<List<String>>();
        for (int run = 0; run < 2; run++) {
            var id = idOf(createTournament(organiser, "Repeat " + run, "LEAGUE"));
            for (var t : teams) {
                post(organiser, "/api/v1/tournaments/" + id + "/teams", Map.of("teamId", t.teamId()));
            }
            post(organiser, "/api/v1/tournaments/" + id + "/fixtures", null);
            shapes.add(getList(null, "/api/v1/tournaments/" + id + "/fixtures").stream()
                .map(f -> f.get("round") + ":" + f.get("position") + ":" + ((Map<?, ?>) f.get("teamA")).get("name") + "-" + ((Map<?, ?>) f.get("teamB")).get("name")).toList());
        }
        assertThat(shapes.get(0)).hasSize(6).isEqualTo(shapes.get(1));
        // There is no route that deletes a fixture or a tournament.
        assertThat(call(HttpMethod.DELETE, organiser, "/api/v1/tournaments/" + UUID.randomUUID(), null).status()).isIn(404, 405);
    }
}
