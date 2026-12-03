# ADR-024: Court and cricket tools in the customer assistant

Status: accepted (2026-12-03). Extends ADR-009 (Python AI service), ADR-020 (topic guardrails).

## Context

BOOKING and CRICKET messages used to get a fixed pointer ("use the venues page"). The product now has courts, bookings, scored matches, teams and tournaments, so the assistant can answer from real records. The rule that governs everything else still holds: Java owns every number; the model never invents one.

## Decision

Six READ tools and one WRITE tool in the Python service, all calling public Java REST routes with the caller's own token:

| Tool | Kind | Sign-in | Source |
|---|---|---|---|
| `search_venues`, `get_court_slots` | READ | no | `/api/v1/venues...` |
| `get_match_summary` | READ | not with a match id; "my latest match" needs it | `GET /api/v1/matches/{id}/summary-facts` |
| `get_player_stats` | READ | no (own players and public profiles only) | `/api/v1/public/players`, `/players/{id}/stats` |
| `get_head_to_head`, `get_team_insights` | READ | yes, own teams only | `/api/v1/teams/{id}/head-to-head/{other}`, `/insights` |
| `book_court` | WRITE | yes | `POST /api/v1/bookings` |

- **Facts are built in Java.** `MatchSummaryFacts` (result, innings, top batters and bowlers, best partnership, turning-point over) is deterministic. The model may only re-word it; the wording is kept only if every number in it is in the facts (`grounded`), otherwise the deterministic text is shown. A fake model that invents "98 runs" is tested.
- **`book_court` only holds a slot.** It goes through the existing proposal, single-use confirmation token and `ai-<nonce>` idempotency key. `prepare` re-reads the venue, court and slots, refuses non-whole, taken or past-6-hour requests, and the text says the slot is not paid. Payment stays on the My bookings page; the assistant never pays, cancels or refunds.
- **Gear suggestions** use a player's stats only when the player is the caller's own linked account and has `publicProfile` on, need at least 30 balls in one ball type, and always show the reason with the real numbers. A hidden profile gets an explanation and no stats are read.
- **Topic gate.** New narrow rules route "head to head", "match summary", "stats of <name>", "nets in <city>" and "based on my stats" to BOOKING/CRICKET. Dispatch is in code (`app/agent/play.py`), not by the model.
- No new route is public except the read-only facts routes, which sit behind the same visibility rules as the scorecard.

## Alternatives

1. Let the model call the tools freely (rejected: dispatch and the booking write must be decided in code; the existing agent already does this for orders).
2. Generate the summary text only with the model (rejected: numbers could drift; the grounding check exists for this).
3. Book and pay in chat (rejected: payment is out of the assistant's authority, see ADR-009).

## Trade-offs

Phrase rules are narrow, so some natural questions fall to the one-call label step or are refused. A held-out run of 12 phrasings (`ai-service/eval/topic/holdout-play.yaml`, run once, not tuned) decided 9 correctly, left 2 to the label call and wrongly refused 1 ("who won our last game"). That is a small sample and a known limit, not an accuracy figure.

## Consequences

`book_court` is the fourth confirmed customer write. Tests: `test_play_tools.py`, `test_play_agent.py` (chat level, with a fake DSports world), the tool matrix and route sweep, `PlayInsightsHttpIntegrationTest` (real scored match over HTTP) and `SecurityPolicyTest` rows. The UI shows the reply text and chips; dedicated cards for the `play` payload are not built.
