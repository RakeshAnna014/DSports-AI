# Load test (read paths): what was measured and what it does not show

Script: [tools/loadtest/browse.js](../../tools/loadtest/browse.js) (k6). Run on 2026-12-03.

**Setup (not production-like):** one Windows developer laptop; k6 in Docker; the Java backend (a local build from before the Part E changes, `local` profile, in-memory rate limits) and PostgreSQL on the same machine; demonstration data; other work (image builds) was not running during the measurement window apart from idle containers. 20 virtual users for 60 seconds, each picking a request by weight (60% catalogue page, 20% venues, 15% live matches, 5% readiness) and pausing up to 0.5 s.

| Measure | Result |
|---|---|
| Requests | 4,674 in 60 s (about 77 per second) |
| Failures | 0 (0.00%), every check passed |
| All requests, p50 / p95 / p99 | 6.1 ms / 10.2 ms / 15.4 ms |
| Catalogue page p50 / p95 | 6.8 ms / 11.1 ms |
| Venues list p50 / p95 | 4.1 ms / 7.3 ms |
| Live matches p50 / p95 | 3.8 ms / 6.9 ms |
| Slowest single request | 98.8 ms |

**What this does not show:** anything about Cloud Run (cold starts, network, a managed database); login, search with the AI service, checkout, booking, payment, scoring or the Postgres-backed rate limiter under load (none of those were driven); behaviour with real data volumes (the demonstration catalogue is small); behaviour above 20 concurrent users; the new production images (the run used the already-running local backend). The test sends no authenticated traffic. Treat the numbers as "the read paths are not obviously slow on a laptop", not as a capacity figure.

Re-run: `docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 -e VUS=50 -e DURATION=120s grafana/k6 run - < tools/loadtest/browse.js` (on Git Bash prefix with `MSYS_NO_PATHCONV=1`).
