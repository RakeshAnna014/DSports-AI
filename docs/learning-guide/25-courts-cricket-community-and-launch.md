# 25. Courts, cricket, tournaments, community and launch readiness

Added 2026-12-04. The earlier chapters (01 to 24) were written before the sports-platform work. This chapter is the map for it. It points to the real files and ADRs; it does not repeat them. Every claim here is checked by a test or an ADR named beside it.

## 25.1 What was added, in the order it was built
| Area | Where it lives | Read first |
|---|---|---|
| Court booking (venues, courts, holds, payment, expiry) | `backend/ground`, `BookingPaymentFlowIntegrationTest` | ADR-017, ADR-018 |
| Cricket players, teams, matches, ball-by-ball scoring, offline scoring | `backend/cricket`, `frontend/src/features/cricket`, `testdata/cricket-engine` | ADR-019, `backend/cricket/README.md` |
| Product photos and staff product tools | `backend/catalog` (`media`, bulk, wizard), `frontend/src/features/staff-products` | ADR-021, ADR-022 |
| Assistant topic guardrails | `ai-service/app/guard`, `eval/topic` | ADR-020, `docs/ai/18-topic-guardrails.md` |
| Tournaments and scorer invite links | `backend/cricket` (`tournament`, `ScorerInvite`) | ADR-023 |
| Assistant tools for courts and cricket | `ai-service/app/tools/play_tools.py`, `app/agent/play.py` | ADR-024 |
| Community posts, responses, reports, follows, feed | `backend/cricket` (`Community*`), `frontend/src/features/community` | ADR-025 |
| Launch readiness (Razorpay, RS256, shared limits, Docker, Cloud Run) | `backend/payment`, `backend/identity`, `backend/bootstrap`, `.github/workflows` | ADR-026, `docs/runbook/` |

## 25.2 Ideas worth learning from this work
1. **An append-only log with projections.** Scoring writes ball events that can never be changed (database triggers refuse UPDATE, DELETE, TRUNCATE). Scorecards, standings, awards and career statistics are computed from the log. A shared set of golden vectors is replayed by both the Java and the TypeScript engine, so the offline phone and the server cannot disagree without a test failing.
2. **Single-use secrets.** A scorer invite is a random secret shown once, stored only as a hash, placed after `#` in the link so a server never receives it, redeemed with one atomic conditional update (ten at once: one wins), and every refusal looks the same.
3. **Compute, don't store, when you can.** Tournament standings and leaders are functions of scored matches; there is nothing to get out of date.
4. **Privacy by construction.** A community response is readable only by the post's author; posts refuse phone numbers, e-mails and links on the server; there is no messaging. The UI mentions this but the server is the control.
5. **Atomic claims against races.** The same pattern, `UPDATE ... WHERE state = old` and read the row count, now protects invite redemption, refresh-token rotation and the shared rate limiter. If your check and your write are two statements, two requests can both pass the check.
6. **Ports and switches.** The payment gateway, notification provider, rate-limit store and signing algorithm are chosen by configuration behind an interface, with the safe local choice as the default and start-up refusing unsafe production combinations (`ProductionSafetyCheck`).
7. **Honest boundaries.** The assistant never invents a match, score or booking; it calls read tools whose answers come from Java, and booking is a confirmed write that only holds a slot.

## 25.3 How to read the code (suggested order)
1. `docs/adr/ADR-017` then `backend/ground` `HoldBookingUseCase` and `ExpireHeldBookingsJob`.
2. `docs/adr/ADR-019`, then the cricket engine tests and `testdata/cricket-engine`.
3. `docs/adr/ADR-023` and `ScorerInviteUseCase`; then `TournamentHttpIntegrationTest`.
4. `docs/adr/ADR-025` and `CommunityUseCase`, then `Community.test.tsx`.
5. `docs/adr/ADR-026`, `RateLimiterConfig`, `RazorpayWebhookUseCase`, `JwtTokenProvider.rsa`, `.github/workflows/_deploy.yml`.

## 25.4 Exercises
* Break the atomic claim in `RefreshTokenR2dbcRepositoryAdapter.claim` (replace it with read then write) and run `RefreshRotationHttpIntegrationTest`: which test fails and why?
* Start the backend with `--spring.profiles.active=prod` and no other settings; read the refusal; then fix each item it names.
* Add a new community post kind end to end (migration, use case, controller, tests, UI). Which existing test tells you that you forgot the security policy row?
