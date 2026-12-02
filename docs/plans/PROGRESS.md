# Cricket build: progress

Read this, `DECISIONS-LOG.md` and `git log` first after any context reset. Never redo a finished gate. Rules: never push, never rewrite commits, new migrations only, no weakened tests.

Branch `feature/ground-booking`. Started this run at `3591c8a`.

## Gate list (ordered)

| Gate | What | State |
|---|---|---|
| 2f-0 | CI + shared engine vectors | done (reviewed) |
| 2f-1 | TypeScript scoring engine, replay of all vectors, TS-made vectors replayed by Java, property tests | **done** (d6166e9, 6181fd2) |
| 2f-2 | Durable IndexedDB queue, journal, pure reducer (no UI) | **done** (see report; to be re-verified in a clean worktree with 2f-3) |
| 2f-3 | Server additions: engine-state route, engineVersion + state fingerprint, `mine`/`clientEventId` on events, `tappedAt` (migration V57) | **done** (d3c25ef, cc7d122, 938c8b0) |
| 2f-4 | Sender, local view, scorer screen states, conflict / set-aside sheets, emulated e2e, real-phone script 7c | **done** (a3e96df, 7fda349, 1b6e48e, 854209d + docs/7c commit) |
| 3a | Match analytics and commentary from the log (public route `GET /api/v1/matches/{id}/analytics`), charts on the public scorecard (SSE not built: see DECISIONS-LOG) | **done** (f60fa55; frontend verified in a clean worktree 2026-11-23, backend verified with 3b) |
| 3b | Career stats projection `player_match_stats` (V58, rebuildable), `GET /api/v1/players/{id}/stats` public, admin rebuild | **done** (e2ad4e4, 7be7e29) |
| 3c | Career stats screen (player page `/p/:id`), linked from the public scorecard (adds `playerId` to the public scorecard) | **done** (c515e61) |
| 3d | Guest players linked to a real account by the organiser (owner decision): met by the existing claim + approval flow, id kept (test) | **done** (03e9e26) |
| 3e | Optional shot direction after a scoring ball (off by default) and the wagon wheel (owner decision; migration V59) | **done** (backend f0c2d6a; screen and wheel in the next commit; scorer-screen flow has no page-level test) |
| 4a | Tournaments (no fees): aggregate, teams, groups, fixtures, migration | **partly done**: pure `Fixtures` (round robin by the circle method, seeded knockout first round with byes) is built and tested (`FixturesAndTableTest`). NOT built: the `Tournament` aggregate, V61 tables, use cases, routes, SecurityPolicyTest rows, HTTP test |
| 4b | Points table with NRR, leaderboards, awards | **partly done**: pure `PointsTable` (points, net run rate with the all-out quota rule, ordered by points, wins, NRR, head to head, id) built and tested. NOT built: feeding it from stored fixtures, the route, leaderboards (from `player_match_stats`), awards |
| 4c | Tournament screens (organiser console, public page); fee extension point written in the ADR, no payments | todo |
| 4d | Scorer invite link: single use, 48 h, revocable, sign-in required (owner decision) | todo |
| 5a | AI tools: match summary + report with grounding check | todo |
| 5b | AI tools: player stats, head to head, team insights, ground finder | todo |
| 5c | `book_ground` chat write (proposal + confirmation) | todo |
| 5d | "Looking" and feed, simplest version behind a setting that is off by default | todo |
| final | Fresh-clone full suite x3, whole-branch review, FINAL-REPORT.md | todo |

Gate acceptance criteria and edge-case lists are written under each gate's heading below before coding starts.

---

## Gate 2f-1: TypeScript scoring engine

**Acceptance criteria**
1. `frontend/src/features/cricket/engine/` holds a pure engine (no React, no network, no `Date.now`, no randomness except an injected seeded generator in test code): `ENGINE_VERSION` = 1, same rules, commands, refusals, fingerprints as Java.
2. Every step of every golden and random vector replays to exactly the recorded answer (result, violation, seq, voids, waivers, fp, status, next, end, resultType, and the whole state where recorded). No vector is edited to make TS pass.
3. A seeded TS generator writes `testdata/cricket-engine/from-ts/seed-NNNN.json` with the TS engine's answers; a Java test replays them through the Java engine and fails on any difference. A TS test checks `from-ts` is current (regenerate and compare bytes).
4. Property tests: undo restores the exact previous fingerprint; fold from scratch equals step by step; refused commands never change state; invariants after every accepted command.
5. The existing scorer screen is untouched.

**Edge cases:** every dismissal type and end; wide/no-ball with runs, byes, leg byes; free hit; last ball of over/innings/match; target reached mid-over; all out with fewer players; last man stands; 2-a-side; undo across over and innings boundary; undo of a wicket that forced a new batter; repeated undo to the start; refusals at every wrong moment; waivers; retired hurt batter returning; mid-over bowler change; abandoned match.

**Design:** state objects have exactly the JSON shape the Java codec writes (so the state *is* its own fingerprint input), immutable updates by spread, ids are strings, nulls are `null`. One module per Java class group: `types`, `rules` (match rules, dismissal table), `innings` (the 650-line engine), `match` (MatchScoring + MatchScore + result), `log` (effective, planUndo), `wire` (the request body parser, mirrors `CommandBody.toCommand`), `session` (log + undo runner used by tests and later by the queue), `rng` (seeded generator, test/tool use only).

**Report (done).** Commits `d6166e9` (engine, vectors, tests) and `6181fd2` (Java replay of the TypeScript vectors, docs). Built and checked in a clean worktree with a real `pnpm install`: `tsc -b` clean, lint clean, vitest 48 files / 724 tests (441 before, 283 new), `vite build` ok; backend `mvn test` 1,186 tests, 0 failures.
* **Engine files** (`frontend/src/features/cricket/engine/`): `types`, `rules` (match rules, dismissal table), `innings` (port of `ScoringEngine`), `match` (port of `MatchScoring`, status, result, next action), `log` (effective log, `planUndo`, step runner), `wire` (request body parser/writer), `vectorExpect`, `tsVectors` (seeded generator, mulberry32), `index` (public face).
* **Replay:** TypeScript replays 6 golden + 120 Java random files (about 4,860 steps) with **zero** differences on the first run, no vector edited. Java replays 100 TypeScript-made files (3,219 steps, 76% accepted, every command, dismissal and end reason accepted at least once) with zero differences.
* **Hard to match:** nothing needed a second attempt. The risks I watched were Java's `computeIfPresent` on a null id (lone batter), `LinkedHashMap` insertion order (a JS `Map` keeps it), integer division (`Math.trunc`), and that a wide's runs type is dropped (the wire parser normalises it as the Java `Delivery` constructor does).
* **Tests added:** 138 vector replays, 5 generator/from-ts, 9 properties (invariants over every accepted step, refusal returns the same log, earlier states never edited, undo restores the fingerprint for 2,500+ commands and 1,500+ balls, undo to the empty match, replay equals step by step), 27 rule scenarios, 13 purity checks; Java `TsVectorsReplayTest` (2).
* **Known limits:** no super over or DLS (not in Java either). CI has still not run on GitHub (never pushed).
* **Edge cases covered:** all listed in the gate's list; "caught/hit-wicket combination" is covered only as separate dismissal kinds (the engine has no combined dismissal).

---

## Gate 2f-2: durable queue, journal and reducer (no UI)

**Acceptance criteria**
1. `frontend/src/features/cricket/offline/` holds a pure **reducer** (`queueReducer`) over a `QueueState` and a **storage interface** with two adapters: an in-memory one (tests) and a hand-written **IndexedDB** one (`dsports-scoring` database; stores `queue`, `journal`, `engineState`, `meta`; no library).
2. A ball is accepted only after it is committed: `enqueue` returns the new state AND the storage mutations; the caller commits them in **one transaction** and only then shows the ball. A failed commit leaves the state unchanged and reports `STORAGE_FAILED`; nothing is half saved.
3. Cap 600 items per match (D4): the 601st tap is **refused** (`QUEUE_FULL`), never dropped; warning level at 150.
4. Each item gets `clientEventId` (injected id function, works over plain http: no `crypto.randomUUID`/`subtle`) and `expectedSeq = confirmedSeq + position`, fixed at enqueue (D5/D6). Undo of a queued ball appends an UNDO item whose voids come from the local `planUndo` (D6).
5. The queue predicts with the 2f-1 engine: enqueue validates the command against the local log (confirmed + queued items). A command the local engine refuses is **not** queued (the scorer is told the rule), so the queue never contains something the engine already knows is illegal.
6. Journal (append-only): `enqueued, sending, confirmed, replayed, conflict, rejected, parked, rebased, discarded` with caller-supplied time. **Conservation:** `enqueued = confirmed + parked + discarded + waiting` after every step of a random sequence of tap / send ok / network failure / lost answer / conflict / rejection / lock / reload / discard; order preserved; ids unique; expectedSeq contiguous; an item leaves the queue only by a 200 or a confirmed discard.
7. Reload: `loadQueue(storage, matchId, userId)` rebuilds exactly the state (including in-flight items, which are retried with the same id). A corrupted row is **parked with a reason**, never dropped (a log that no longer folds parks the queue). Queue belongs to a user id (D15): another user sees it as set aside and cannot send it.
8. Self-check: `selfCheck(state, serverView)` compares the engine fingerprint at the server's seq with the server's `stateFingerprint` and says `ENGINE_VERSION_UNSUPPORTED` / `FINGERPRINT_MISMATCH` → offline scoring off; **every queued item stays** (sendable, reviewable).
9. Export: `exportText(state)` gives readable text + JSON of unsent items ("Copy unsent balls").
10. Tests: reducer unit tests; conservation property test; storage failure, cap, quota, corrupted row; the **storage contract suite** runs against memory in vitest and against real IndexedDB in Chrome through the emulated e2e (no `fake-indexeddb`, D12).

**Edge cases:** 1 / 10 / 600 / 601 items; reload with in-flight item; same item acknowledged twice; out-of-order acknowledgement (rejected as a bug, parked); network failure mid-flush; server already has some items (replayed); conflict then rebase keeps ids; discard needs the exact item; two users on one phone; IndexedDB missing / blocked / full / throws on open; clock skew (time is data, never read); non-ASCII labels (names are labels only, never in the fingerprint).

**Design:** item statuses `WAITING | IN_FLIGHT | SET_ASIDE(reason)`; `CONFIRMED`/`DISCARDED` leave the queue store and live only in the journal (conservation counts them from the journal). Events (all pure): `tap(command|undo, now, newId)`, `sendStarted`, `sendSucceeded(seq, replayed)`, `sendFailedNetwork`, `conflict(view)`, `rejected(violation)`, `locked(until)`, `forbidden`, `rebase(accept)`, `setAside(reason)`, `sendAgain`, `discard(index)`, `serverState(view)`. Each returns `{ state, mutations[] }`; the shell (2f-4 sender) applies mutations atomically via `storage.commit`. This keeps the logic testable without a browser.

**Report (done).** Code in `frontend/src/features/cricket/offline/`, README there. Tests: 32 + 7 (queue unit 29, conservation 1, contract 2, purity/labels 7). Real Chrome: `node e2e/idb-contract.mjs` meets the storage contract against real IndexedDB over plain http (page was not a secure context).
* **Bugs the tests found in my own first version (all fixed with tests):** (1) `expectedSeq` is the *last seq seen*, so an item's `expectedSeq` is its own seq minus one (the fake server, which copies the real server's check, refused every first item); (2) after a reload the self-check compared the saved fingerprint with the log *plus* the confirmed tail, so it turned offline scoring off by itself; (3) a sync while a conflict was open silently unblocked the chain and left items that no longer applied (now it stays blocked, and a chain that does not fit the server's log is itself a conflict); (4) the next item number came from row contents, so an unreadable row could have been overwritten by a new item (now from storage keys).
* **Property run:** 30 seeded sequences x 120 operations (3,600 steps, about 3.4 s) of tap, undo, send with network failure / lost answer, other scorer scoring, screen open, rebase / keep theirs, lock, scorer removed, send again, discard, reload. After every step: conservation, journal counts, storage mirrors state, chain contiguous, unique ordered ids, no id twice on the server, nothing lost; deep fold check every sixth step. The same sequences at 120 x 140 (16,800 steps) also passed before they were shrunk for speed.
* **Known limits / left for 2f-4:** the sender loop (backoff, 401 refresh, `online` event, lease check), the screen states, and the fallback to online one-at-a-time scoring when offline scoring is off (the queue only refuses taps with `OFFLINE_SCORING_OFF`). The conflict/`REJECTED`/`LOCKED` block is not persisted: after a reload the first send meets the same answer again. The IndexedDB contract is not in the GitHub workflow (no browser step there).


---

## Gate 2f-3: server additions (V57)

**Report (done).** Commits `d3c25ef` (backend main, migration, unit tests, vector samples), `cc7d122` (HTTP and persistence integration tests, security rows), `938c8b0` (frontend parser, types, docs).
* **Built:** `GET .../scoring/engine-state`; `engineVersion` + `stateFingerprint` on `ScoringView`; `mine` / `clientEventId` / `tappedAt` on events (also in a 409 conflict answer); `tappedAt` request field; V57 `ADD COLUMN tapped_at` + CHECK `tapped_at <= created_at`; `StateFingerprint` (reflection, cached); `CommandWire` (the one writer of a command body, shared with the vectors); `EngineState`.
* **Proofs:** the server's fingerprint equals the recorded one at all 5,000+ accepted steps of golden, Java-made and TypeScript-made vectors; the Java-written sample route answers (`testdata/cricket-engine/server/`) are read by the TypeScript parser, folded by the TypeScript engine and give the same fingerprint (own-events and foreign-events samples, the second with undos); view fingerprints equal the golden file's at every step through the real use case.
* **Integration (Docker):** 60 queued items in order (log, snapshot = fold, fingerprints agree); two tabs sending the same batch at once (every item applied by exactly one tab, replayed to the other, same seq to both); 20 lost answers then resend from the start; second scorer midway then rebase with same ids; deadline mid-flush then admin unlock then the original ids go in; scorer removed mid-flush; engine-state access matrix; `tappedAt` clamped / dropped / bad value is a 4xx. V57: round trip, database refuses a later tapped time, insert with and without, UPDATE / DELETE / TRUNCATE still refused, upgrade of a database that already holds V56 events.
* **Found by self-review and fixed with tests:** an absurdly old `tappedAt` (year -999999999) parsed fine but overflowed PostgreSQL's timestamp range (a 500): now dropped when older than 30 days before receipt; `StateFingerprint` reflection made the fingerprint test 5 s: cached per class (1 s).
* **Not done / for later:** the rate limiter is deliberately not extended to scoring routes (only auth and tickets are limited today), so a 300-item flush is not limited; no separate test was added for that beyond the 60-item batches. The local dev backend on :8080 was restarted on the new jar (the local `dsports` database is now at V57, forward only).
* **Verification:** see the 2f-3 clean-worktree line in the final section of this file once it has run.

---

## Gate 2f-4: sender, local view, screen states, e2e, real-phone script

**Finding that shapes this gate:** the scorer pad takes every choice from the server's `ScoringView` (what is needed next, allowed dismissals, eligible batters and bowlers, the innings tables, what an undo would do). Offline the server cannot answer, so the phone needs the same view built locally from its own log. So 2f-4 starts with a **local view builder** (a TypeScript port of `ScoringViewBuilder`), proved equal to the Java view on the golden match.

**Acceptance criteria**
1. `sender.ts`: sends the chain one at a time, in order, ~5/s; backoff 2, 4, 8 … 30 s; wakes on the `online` event and on the tab becoming visible; `retryNow`; classifies every answer exactly as section 3.2 of the plan (network/5xx, 401 refresh once then sign-in, 403/404, 400/`CLIENT_EVENT_REUSED`, 409 conflict, 409 locked, 422, 429 with `Retry-After`, 200/replayed); only the tab-lease holder sends; checked with a fake API and fake clock.
2. `localView.ts`: builds a `ScoringView` from the phone's log and a name map (kept from the last server view); on the golden match (and the undo match) it equals the Java view after every step (a Java-written sample of views is committed beside the engine-state samples).
3. The scorer screen shows the section 7.3 states (online, offline, waiting n, sending i of n, retrying, needs sign-in, conflict, rejected, locked, set aside n, offline scoring off, read only) with the pad off exactly where D14 says; unconfirmed balls dashed; "Keep this page open while scoring offline."; warning at 150; full at 600; "Copy / Download unsent balls".
4. Conflict sheet: the other scorer's balls (from `eventsSince`/engine-state), a preview (`previewRebase`), the two choices + "not now"; set-aside list with reasons, Send again, Copy, Download, Discard (named, confirmed) and the admin-unlock instruction (D8).
5. Fallback: if IndexedDB is unavailable or the self-check fails, the screen behaves exactly as today (one change at a time, online) with a banner; nothing queued is dropped.
6. The existing scorer screen tests keep passing unchanged where the behaviour is unchanged.
7. `e2e/cricket-offline.mjs` (emulated phone: Chrome context offline, 40 balls incl. wicket, wide, no-ball + free hit, over change, undo; close and reopen the tab; reconnect; flush in order; laptop context shows the final score; DB row count exact) with the local-database guard; conflict scenario (second API client scores 2 balls); lock scenario.
8. `docs/SETUP-AND-DEMO.md` gets script 7c (real phone, airplane mode) with the exact balls and the expected totals, and an automated test checks the scripted numbers.

**Edge cases:** reload while sending; killed tab; token expiry while offline; two tabs; IndexedDB full; engine version mismatch after a deploy; 320 px phone; very long and non-ASCII names; slow 3G; every server error status (403/404/409/422/429/5xx).

**Report (done).** Commits `a3e96df` (sender), `7fda349` (local view + Java view samples), `1b6e48e` (offline screen), `854209d` (emulated e2e), and the docs / 7c commit.
* **Built:** `sender.ts` (drain loop: one at a time, in order, ~5/s, lease checked before each send, every answer one queue step), `sendErrors.ts`, `httpSendApi.ts`, `engineStateApi.ts`, `localView.ts` (port of `ScoringViewBuilder` + `Scorecard`), `useOfflineScorer.ts`, `UnsentSheets.tsx`, `OfflineScorerPage.tsx`, `LegacyScorerPage.tsx` (the previous screen, one line changed: it takes the tab lease from its parent) and a thin `ScorerPage` gate (offline screen when IndexedDB + ready + self-check, otherwise the previous screen; balls waiting always get the offline screen).
* **Proofs:** local view equals the Java view after each of the 36 golden commands (innings tables, choices, needs, undo wording, result, fingerprint); 21 sender tests incl. 25 chaos seeds; 16 screen tests (every state of plan 7.3, the pad off exactly where D14 says, names in any script and very long names); the 7c numbers are checked against the doc by a test; **emulated browser run `e2e/cricket-offline.mjs` passes against the real backend and database** (13 offline balls, killed tab, flush once each in order with no gap and no duplicate id, laptop and phone agree; conflict with another scorer then rebase; window closing then admin unlock); `cricket-ui.mjs` (updated for the new banner) also passes.
* **Found while building and fixed:** the names were missing after a reload offline (the server's pre-innings view had overwritten the setup's names: now merged); the conflict sheet listed none of the other scorer's balls when the other scorer was the same account on another device (now theirs = not in this phone's own queue); an administrator's unlock caused a "someone else scored" decision about an event that cannot change the score (now ignored for conflicts; tested); after picking a batter the chooser is replaced at once by the bowler chooser (a script assumption, not a screen bug).
* **Known limits:** real-phone script 7c is for the user (see the final report); CI does not run the browser scripts (no browser step in the workflow); the screen's `REJECTED` / `CONFLICT` choice is not persisted across a reload (the first send meets it again); a phone that has never opened the match online cannot score it offline (the first open needs the server's log); no service worker, so a closed browser cannot reopen the page with no network (D10).

---

## Gate 3a: match analytics and commentary (public)

**Acceptance criteria**
1. `MatchAnalytics.of(setup, log, playerName, teamName)` is a pure domain function over the commands in force: runs and wickets in each over (Manhattan), the running total after each over (worm, run rate), the partnership for each wicket (and the unbroken last one) and one commentary line per ball; undo changes the answer because the log is replayed; no id leaves it (names and numbers only).
2. `GET /api/v1/matches/{id}/analytics` is public (path only, like the scorecard), read-only, 404 for a match that has not started (the same answer as for one that does not exist), ETag `"<seq>-<digest>"` with 304; every other path under it stays behind a sign-in; `SecurityPolicyTest` pins it.
3. The public scorecard page shows commentary, runs per over, the worm and the partnerships (plain SVG, each chart also described in words for screen readers), asking again only when the scorecard's seq changes.
4. Checked on the hand-scored golden match: 11 + 11 runs in the two overs, 2 wickets in over 1, partnerships 11 (4 balls), 0 (1), unbroken 11 (7), 14 commentary lines for the first innings, the two wicket lines with the score.

**Edge cases:** nothing scored; innings just started (no over yet); an over in progress (partial bar, partial point); wides and no-balls (they belong to the over being bowled, not counted as balls); maiden only when six legal balls and no runs; retired-out batter closes a partnership; an undo that reopens an innings; the other-innings partnership split; names in any script; 30+ commentary lines (newest first, show all).

**Design:** one function in the domain (no Spring, no clock), one use-case method that only reads the log, one controller method. The charts are SVG, not a library (no new dependency). The wagon wheel is **not** built: it needs where each shot went and the scorer does not record that (recorded in DECISIONS-LOG, not estimated).

**Report.** Domain `MatchAnalyticsTest` (7), `PublicMatchesUseCaseTest` (+3, 19 in all), `SecurityPolicyTest` (114 rows, +6 for the route and its neighbours), frontend `AnalyticsPanel.test.tsx` (10) and the existing public page tests (26 pass); HTTP integration test added to `CricketScoringHttpIntegrationTest` (public 404 before the start, 200 after, names only, ETag and 304, the tag moves with a ball, no other path opened).

---

## Remaining gates: acceptance criteria and edge cases (written before coding; none of these is built yet)

Each follows the gate loop: design note, tests first, small commits, clean-worktree verification (frontend, backend unit, Docker integration, the browser script that applies), adversarial self-review, report. Existing rules apply to every one of them: append-only log, server is the authority, public data is names and numbers only, new migrations only (next free number V58), every new route in `SecurityPolicyTest`.

### 3b Career stats projection
**Acceptance:** `player_stats` (V58) is a **rebuildable projection** of the ball log, never a source: per player and ball type (tennis / leather kept apart, recommended in the plan): matches, innings, runs, balls faced, not-outs, highest score, 50s and 100s, fours, sixes, balls bowled, runs conceded, wickets, best bowling, maidens, catches, stumpings, run-outs. Computed by a pure domain function over the same replay as `MatchAnalytics`, for matches that have finished (completed, or abandoned after a ball: decision to record). Updated when a match finishes and by a rebuild job that recomputes every player from the logs and gives the same numbers (a test proves incremental equals rebuild). `GET /api/v1/players/{id}/stats` (public: names and numbers, nothing for a player with no finished match). An undo after finishing (inside the 24 hours) or an admin unlock recomputes that match's contribution. **Edge cases:** guest vs claimed player (stats follow the player id, a claim keeps them); the same player in both teams of one match (refused earlier); retired hurt (not out); run out of the non-striker (balls faced not charged to him); a wicket on a no-ball (none); wides and no-balls not counted as balls faced or bowled; byes and leg byes not charged to the bowler; a 2-player side; two matches finishing at once (the rebuild is idempotent); a deleted team.

### 3c Stats screens
**Acceptance:** a player page (career table, per ball type), linked from the public scorecard; mobile layout at 320 px; the figures equal the API's; empty state for a player with no finished match. **Edge cases:** very long and non-ASCII names; a player with only bowling; a player who never batted.

### 4a Tournaments: aggregate, teams, groups, fixtures
**Acceptance:** `Tournament` (name, organiser, city, dates, format league / knockout / groups then knockout, points rules: win 2, tie or no result 1 by default as configuration, entry fee in rupees as `NUMERIC(12,2)` like the booking module) with teams, groups and fixtures; each fixture is an ordinary `Match` with a `tournament_id`; only the organiser edits; a team can be in a tournament once; fixtures generated for a league (round robin, each pair once, deterministic) and for a knockout (seeded, byes for odd counts); migrations V58 onwards, forward only, with the same append-only care as the log (a fixture that has a log is never deleted). **Edge cases:** 2 teams, 3 teams (byes), 16 teams; a team withdrawing after fixtures exist; a match abandoned (counts as no result); a fixture changed after it started (refused); two organisers editing at once (version check).

### 4b Points table, net run rate, leaderboards, awards
**Acceptance:** points table (played, won, lost, tied, no result, points, NRR) as a **pure function** over finished fixtures; NRR = runs scored / overs faced - runs conceded / overs bowled, with a side bowled out counted as having faced its full quota (as in the plan); ties broken by points, then wins, then NRR, then head-to-head (written down); leaderboards (most runs, most wickets, best strike rate and economy with a minimum-balls qualifier, most sixes) from the stats projection; awards (player of the match by a points formula recorded in the ADR). **Edge cases:** NRR with an abandoned match, a rain-shortened chase (revised target), 0 balls faced, a team that has not played, equal NRR; the table recomputed after an undo.

### 4c Entry fees and tournament screens
**Acceptance:** an entry fee is paid through the existing payment module with the mock gateway (the doc says so on the page), idempotent, refundable by the organiser before the first fixture; the organiser console (create, add teams, generate fixtures), a public tournament page (table, fixtures, leaderboards). **Edge cases:** paying twice, paying after the tournament starts, a refund of a partial payment, the organiser removing a team that has paid.

### 5a AI: match report and match summary tool
**Acceptance:** Java gives the facts (top scorers, turning-point over, partnerships) from `MatchAnalytics` and the stats; the AI service tool `get_match_summary` reads them over the public REST route; the model may only re-word them and every number in its text must be in the facts (the existing grounding check); a report is labelled as written by an AI. **Edge cases:** a match with no facts, a tie, an abandoned match, the model inventing a number (rejected), prompt injection in a player name (treated as data).

### 5b AI: stats and insight tools, ground finder
**Acceptance:** read-only tools `get_player_stats`, `get_head_to_head`, `get_team_insights`, `search_grounds`, `get_ground_slots` over the Java REST API with the caller's token; role-gated; the tool matrix and route sweep classify each. **Edge cases:** a player the caller may not see, an unknown id, a very large result (capped), the model asking for a route it has no tool for.

### 5c AI: `book_ground`, Looking, feed
**Acceptance:** `book_ground` is a confirmed WRITE (proposal then a confirmation token, exactly like the return and reorder writes); "Looking" (find players, umpires, opponents) and the feed are **product decisions** the plan leaves open (the open questions are unanswered): they are listed in FINAL-REPORT for the owner and not built.

---

## WHERE TO RESUME (updated 2026-11-23, after 3e and the pure core of 4a/4b)

Committed, not pushed: everything through 3e, plus `domain/tournament/Fixtures.java` and `PointsTable.java` with their tests.

Verified so far:
* Frontend in a clean worktree with a real `pnpm install` at the 3a commit: `tsc -b`, lint, `vite build`, 827 tests, all green. Since then, in the working tree only: `tsc` and lint clean, 143 tests of the cricket public and scoring folders green (includes 3c and 3e).
* Backend, working tree, Docker: `CricketScoringHttpIntegrationTest` 30/30 (includes 3b stats, 3e shots), `ScoringPersistenceIntegrationTest` 24/24 (V58 and V59: round trip, constraints, upgrade from V57 with the guards, append-only), `SecurityPolicyTest` 129, cricket unit tests for the new code green.
* **Never run in a clean worktree: 3b to 3e and the tournament core.** The full backend suite (`mvn test` for the whole backend, then the Docker integration tests), the full frontend suite, and the browser scripts (`e2e/cricket-offline.mjs`, `e2e/cricket-ui.mjs`) must still be run after the next gate. `docs/api/java-backend.md` has not been regenerated since 3a (it needs the running backend's `/api-docs`; routes added since: `GET /api/v1/players/{id}/stats`, `POST /api/v1/admin/cricket/stats/rebuild`, `POST /api/v1/matches/{id}/scoring/shots`, and the analytics `shots`).

Next, in order:
1. **4a persistence and routes.** Migration **V61** (next free number; V60 is the players' `public_profile` flag, see Gate 0): `tournaments` (id, name, organiser_id, city, starts_on, ends_on, format LEAGUE | KNOCKOUT | GROUPS_THEN_KNOCKOUT, points_win/tie/no_result, status, version, created_at), `tournament_teams` (tournament_id, team_id, group_no, seed, withdrawn; unique per team in a tournament), `tournament_fixtures` (id, tournament_id, round, position, team_a, team_b nullable for a bye, match_id nullable unique). Use cases: create, add and remove a team before the first fixture has a log, generate fixtures with `Fixtures`, create the fixture's `Match` through `ManageMatchesUseCase.create` and store `match_id`. Organiser-only edits, version check (OPTIMISTIC_LOCKING_CONFLICT). Every route goes into `SecurityPolicyTest` (public: read a tournament; organiser: the rest, decided in the use case). No fees (owner decision): see the ADR paragraph "Tournaments: the fee extension point".
2. **4b**: map each completed fixture's score to `PointsTable.Played` (runs, balls, all out, quota from the innings' own overs), public `GET /api/v1/tournaments/{id}/table`; leaderboards (most runs, wickets, sixes; strike rate and economy with a minimum-balls qualifier) from `player_match_stats` restricted to the tournament's matches; player of the match by a points formula written in the ADR.
3. **4c** screens: organiser console and public tournament page. **4d** scorer invite link (single use, 48 h, revocable, sign-in required, SecurityPolicyTest rows; owner decision).
4. **5a, 5b, 5c** AI service tools (`get_match_summary`, player stats, head to head, team insights, ground finder, `book_ground` as a confirmed write) in `ai-service/`; **5d** "Looking" and feed behind a setting that is off by default.
5. **Final step**: fresh clone, whole suite three times, whole-branch review (`git diff origin/main...HEAD`), update `FINAL-REPORT.md`.

Commands and pitfalls: `mvn -B -o -Pintegration-test test -pl bootstrap -am -Dtest=<IT class>` (not `verify`, which repackages the jar and fails while a backend runs; `-Dtest` replaces the `integration` group filter only for the class named); run frontend tools with `pnpm exec` from `C:/...`; restore `frontend/tsconfig.tsbuildinfo` before committing; large shell commands with quotes and heredocs often fail to parse: write the script with the Write tool and run it.

---

## Stabilisation run (2026-11-23), no new features

Clean worktree at HEAD, real `pnpm install`:
* Backend `mvn test` (all modules): first run **failed once**: `FlywayMigrationVersionTest.migrationsContainNoDestructiveStatements` flagged V59's `BEFORE TRUNCATE ON ball_shots` guard. Fixed in c396ef6 by exempting exactly that trigger definition in exactly that file (as V56 already is), with a test that any other TRUNCATE or table is still refused. Re-run: **1,270 tests, 0 failures, 1 skipped** (the opt-in vector writer).
* Backend Docker integration (`-Pintegration-test test`, all modules): **205 tests, 0 failures** (run at the commit before the test-only fix).
* Frontend: `tsc -b` clean, lint clean (0 warnings), `vite build` ok, **842 tests in 60 files**, 0 failures.
Fresh local stack (jar rebuilt, backend restarted so Flyway migrated the populated local `dsports` database V57 -> V59, Vite restarted): `node e2e/venues-ui.mjs`, `cricket-ui.mjs`, `cricket-offline.mjs` all **ALL STEPS PASSED**; `idb-contract.mjs` **contract met (8 fresh databases)**. These are emulated phones, not a real phone.
Not done in this run: regenerating `docs/api/java-backend.md`; the GitHub workflow itself (never pushed); the real-phone script 7c.


---

## Owner brief of 2026-11-24 (Gates 0 to 5)

The brief (pasted by the owner; paste it again to resume) orders the remaining work as Gate 0 (secure what exists, then **STOP** for the owner to push and run CI), Gate 1 tournaments (4a to 4d), Gate 2 AI tools in the customer assistant, Gate 3 community ("Looking" posts and feed), Gate 4 launch readiness (**STOP** before any real external account), Gate 5 final checks. Out of scope: live video, AI video highlights, Pro subscription, invitations to other clubs' teams, native app, DLS, super over, penalty runs, overthrows, tournament entry-fee payments.

**Where the brief does not match the code (found before building):**
* V60 was reserved for the tournament tables here; it is now `players.public_profile` (Gate 0), so tournaments take V61.
* "Guests get no public stats page" is read as *guest players* (players with no account), not signed-out visitors. Signed-out visitors keep reading public scorecards and the pages of linked players, which is what the public routes are for.
* The brief names tools `search_venues`, `get_court_slots`, `book_court`; the older plan in this file says `search_grounds`, `get_ground_slots`, `book_ground`. The brief wins; the code says venues and courts.
* 5d here was "simplest version behind a setting that is off by default"; the brief makes it a full gate (Gate 3).
* The cricket glossary explains DLS and super overs (words only; nothing scores with them). The brief puts both out of scope for the scoring engine, which is unchanged.

### Gate 0: secure what exists (state: built, awaiting the owner's push)

1. **Secret scan** of every commit reachable from any branch (no scanner is installed here, so: `git log --all -p` plus patterns for private keys, service-account JSON, cloud and API key prefixes, JWTs, `password=`/`secret=`/`token=` values, `.env`/`*.pem`/`*.key` files). No real secret found. Findings are reported to the owner in the Gate 0 message (dev defaults `dsports123` and the `JWT_SECRET` local fallback, test fixtures, a committed `node_modules` and `.pyc`/zip files, and the work e-mail address on commits).
2. **Small items:** `java` next to a gear or brand word is shopping (`9133826`); R1 asserts the AI button by accessible name (`e2e/ai-redesign.mjs`); a refused-messages log, an ADMIN-only route `GET /v1/topic/refusals` (JSON or CSV) and the page Admin > Refused messages; the guest-privacy fix did **not** exist and was built (V60 `players.public_profile`, default on; guest or hidden player = 404 and no link on the scorecard; `PUT /api/v1/players/me/public-profile`; switch on the Players page; a notice on claims).
3. The 29 glossary entries were printed to the owner for review (source file `ai-service/app/agent/data/cricket_glossary.json`).
4. Push command and PR description given to the owner.

**Resume point:** after the owner has pushed, merged and pasted any CI failures, start **Gate 1, 4a**: migration V61, the `Tournament` aggregate, use cases and routes around the existing pure `Fixtures` and `PointsTable`.

---

## Product management gate (owner brief of 2026-11-26; build before Gate 1, after the Gate 0 push)

Decisions (owner): variants = family id, photos belong to the family with optional per-variant override; DRAFT added, ACTIVE shown as PUBLISHED; server accepts JPEG and PNG only (content-sniffed, re-encoded, EXIF stripped), the browser converts WebP/HEIC to JPEG first, no new server image library; GCS adapter tested against a fake; internal re-index endpoint with a shared secret (min 32 chars, in `.env.example`, refused without it, not public); default warehouse configured and pre-selected; duplicate = new DRAFT, new SKU, no photos; sourcing prefill = facts only, no images; bulk add = CSV only.

| Step | State |
|---|---|
| 1 Role `CATALOG_MANAGER`, admin screen, role audit, security rules and policy rows | **done** (91fcd4b, 59b9443): catalog managers reach `/api/admin/catalog/products/**` and a read-only view of sports/categories/brands; prices, inventory, orders, returns, users, role grants stay ADMIN |
| 2 Domain and money: **done** (110b193, ba1c402, 5abfd2b, 013ca59, 97dfaf9). DRAFT/publish; `catalog_audit_log` (V61) written in the same transaction as every create, edit, publish, archive, photo, attribute, tag, variant, price and starting-stock change (who, what, before -> after, when), via `AuditedProductAdmin`; `GET /api/admin/catalog/products/{id}/history`; the admin catalog controller admits CATALOG_MANAGER at class level (method security had still been blocking them) and keeps sport/category/brand writes ADMIN; wizard routes under `/api/admin/catalog/products`: `POST /draft` (product + price/MRP + starting stock in the configured default warehouse `app.catalog.default-warehouse-id`, one transaction), `PUT /{id}/price` (MRP >= price, audited), `POST /{id}/variants`, `GET /{id}/variants`, `PUT /{id}/tags`, `POST /{id}/duplicate`, `GET /sku-suggestion`; SKU and slug are suggested and unique; V62 widens prices to NUMERIC(12,2); V63 `product_variants` (family id + label) and `product_tags`. A catalog manager can set price/MRP and STARTING stock only; later stock changes, `/prices`, `/inventory` stay ADMIN | **done** |
| 3 Media: **done** (bd9fa02 and the follow-up fix). V64 `product_media`; `com.dsports.catalog.media`: JPEG/PNG only by content (SVG refused), 5 MB, 6000 px read from the header before decoding, 8 per set, re-encode without metadata with EXIF rotation applied, thumb/card/full, random keys, `MediaStorage` port with local-disk and GCS adapters (GCS tested against a local fake server only), read-only `GET /api/media/{id}/{size}` (nosniff, immutable cache, traversal refused), family photos with per-variant override, main photo, order, alt text, every change audited in the same transaction, 60 uploads per user per hour, orphan cleanup job, ADR-021. A pre-existing bug was fixed on the way: saving a product that already had images (publish, edit, archive) failed with a 500 because the repository did UPDATE on just-deleted image rows | **done** |
| 4 AI re-index: **done**. Publish, edit, archive and attribute changes write an outbox `REINDEX_PRODUCT` message in the same transaction as the change and its audit record (aggregate id `productId@timestamp`); the dispatcher calls `POST /internal/v1/index/products/{id}` on the AI service (`AiIndexClient`; `AI_SERVICE_URL`, `AI_INTERNAL_SECRET`); the AI service `index_one` re-reads the public catalog and indexes the product or removes it (draft, archived, unknown); the endpoint needs the shared secret (>= 32 chars, refused when unset or wrong, constant-time compare, hidden from the API description, no user token), backend refuses to start with a URL and a short secret; documented in `ai-service/.env.example`, `docs/SECURITY.md`, ADR-022 | **done** |
| 5 Staff and customer screens: **done**. Backend: `GET /api/admin/catalog/products/overview` (search, status DRAFT/PUBLISHED/ARCHIVED, sport, brand, low stock, paging; one read model over products, prices, stock and photos) and public `GET /api/catalog/products/{id}/variants` (published sizes only). Frontend (`features/staff-products`): product list (search, filters, low-stock badge, edit, copy, archive with confirmation, history from the audit log in plain words); wizard About / Sizes and colours / Photos (drag and drop, arrows, main photo, descriptions, per-size override, browser WebP/HEIC to JPEG with friendly messages) / Preview and publish (customer-view preview, readiness checklist, publish and archive with confirmation); Manage products in the menu; customer product page size selector; uploaded photos asked at the size each screen needs | **done** |
| 6 Sourcing link: **done**. "Create product draft" on an opportunity approved for sourcing preparation (product candidates only; not for demonstration records, not for demand gaps; only product staff can use it, others are told to ask a catalog manager) opens the wizard with the facts filled in: name, brand, sport, category (matched by name; anything unmatched is listed for the person to fix) and description with model and specifications. Never a price, MRP, stock, supplier, score, margin, market note or picture. Saved as a draft; nothing is published, priced or bought | **done** |
| 7 CSV bulk add | todo |

**Step 2 test results (2026-11-27):** backend unit, every module green with 0 failures (catalog module 105 tests; one pre-existing skip elsewhere); backend integration (`-Pintegration-test`) BUILD SUCCESS, 64 in bootstrap including the new `CatalogManagerHttpIntegrationTest` (4 tests: manager manages and audits, draft + price + stock + invisible until published, variants/duplicate/tags, 403 on payments/refunds/orders/inventory/prices/roles/outbox/sport changes); frontend `tsc` and `eslint` clean, vitest 63 files / 856 tests, `vite build` ok. Real-stack check against the running local backend (`node e2e/product-roles-api.mjs`): 26 of 26 checks pass (manager 403 on refunds, payments, orders, returns, role grants, inventory adjust/stock-in, prices, sport/brand changes, outbox, fulfilment; customer 403 and anonymous 401 on product routes; draft invisible, publish visible, archive hidden again, audit history with the manager as actor); test data removed. There is no admin "users" route in the backend, so none was probed.

**Step 3 test results (2026-12-01):** backend unit, every module green (new: ImageProcessorTest 10, MediaStorageTest 5 incl. GCS adapter against a fake, OrphanMediaCleanerTest 2; SecurityPolicyTest rows for the media routes); backend integration (`-Pintegration-test`) BUILD SUCCESS, including the new `ProductMediaHttpIntegrationTest` (8 tests: three sizes and headers, read-only, traversal, SVG/disguised/oversize/huge-dimension refusals, EXIF removed, family/override, main/order/alt/audit, 8-photo limit, roles and the 60/hour limit) and a publish/edit regression. Real stack (`node e2e/product-media-api.mjs`): 16 of 16 checks; `node e2e/product-roles-api.mjs` still all pass. Frontend not changed in this step, so its suites were not re-run (last run: tsc/eslint clean, vitest 856, build ok). Not verified: the GCS adapter against a real bucket; browser-side upload (no UI yet).

**Step 4 test results (2026-12-01):** AI service (pytest unit, security, inventory, planning, sourcing, support, engineering) 2041 passed (new: `test_index_one.py` 6, `test_internal_index.py` 7); backend unit and integration (`-Pintegration-test`) BUILD SUCCESS (new: `AiIndexClientTest` 4, four outbox cases in `AuditedProductAdminTest`). Live check against the real stack (real backend, AI service, vector index and Gemini; `node e2e/product-reindex-live.mjs` with a shared secret): 11 of 11, a draft (even after an edit) is not in the index and the assistant does not offer it, publishing indexes it within seconds and the assistant offers it, archiving removes it and the assistant stops offering it; all three events DONE; test data removed. Frontend not changed. Note: the internal route is not in the OpenAPI document, so the AI route sweep does not enumerate it; `test_internal_index.py` is its classification. Not verified: network isolation of `/internal` (a deployment control).

**Step 5 test results (2026-12-01):** backend unit and integration (`-Pintegration-test`) BUILD SUCCESS (new: overview and public-variants cases in `CatalogManagerHttpIntegrationTest`); frontend tsc and eslint clean, vitest 68 files / 892 tests (new: prepareImage 6, mediaUrl 2, StaffProductsPage 7, wizard 19, variant selector 2, upload content type 1), vite build ok. Real browser journey (`node e2e/product-management-ui.mjs`, real Chrome, backend, database and photo storage): a catalog manager adds a bat with two sizes and three photos (one a WebP converted in the browser), describes, re-mains and reorders them, previews, publishes both sizes; an anonymous customer sees the product, three loaded photos and the size selector and switches size; the history shows publishing and photos; no console errors or failed requests; test data removed. The journey found and fixed one real bug (browser uploads were sent as JSON, 415). Screenshots in `e2e/validation-results/product-ui-*.png`. Not verified: HEIC conversion (this Chrome decodes WebP but HEIC support depends on the browser; the message path is unit-tested), mobile layout by hand.

**Step 6 test results (2026-12-02):** frontend tsc and eslint clean, vitest all green (new: `sourcingPrefill` 6, four sourcing-button cases in `SourcingApp.test.tsx`, four wizard hand-over cases), vite build ok. No backend change. Not verified live: the button against a real approved record in the AI sourcing service (live records need a research run or buyer entry; demonstration records are deliberately excluded), so this is unit-tested only.

**Resume point:** step 7 (CSV bulk add: template download, upload, row-by-row validation report, DRAFTs created; photos added later in the wizard).
