# Whole-branch review: `feature/ground-booking` (2026-12-04)

Scope: everything on the branch relative to `main` (about 170 commits, 3,300 files: court booking, cricket scoring and offline sync, tournaments, scorer invites, community, product photos and staff product tools, assistant guardrails and play tools, launch readiness). This is a self-review by the author of the change, not an independent audit. No penetration test or certification has been done.

## 1. Risks, most important first
| # | Risk | Why it matters | State / next action |
|---|---|---|---|
| 1 | **The branch is far too large to merge as one change.** | Nobody can review 3,300 files at once; a regression is hard to bisect. | Merge in stages (ground, cricket, product tools, assistant, community, launch) or review per commit; `main` is untouched. |
| 2 | **Payments were never run against a real gateway.** Razorpay is tested only against a local fake HTTP server; the web app has no Razorpay Checkout form, so a customer cannot yet pay through it. | The first real payment is the first real test. | Staging with Razorpay **test** keys and a Checkout form are the next steps (runbook section 4). |
| 3 | **Nothing has been deployed.** The Cloud Run workflows have never run (YAML parse only). The AI service image did not build here (network). | Deployment problems appear only on the first run. | Owner supplies the accounts in `docs/runbook/launch-readiness.md`; deploy to staging first. |
| 4 | **Auth tokens are kept in `localStorage`** (known since the security pass). | Any XSS reads them. | Cookie-based session needs an ADR and a CSRF design; not started. |
| 5 | **Per-address rate limits behind a proxy.** Behind Cloud Run every client looks like the proxy, so the login limit would be shared by everyone. | Either all users throttled or the limit useless. | Needs a trusted-proxy setting; until then set limits at the gateway. |
| 6 | **No e-mail or SMS delivery.** Notifications exist in the app only. | Booking and payment messages never leave the app. | Vendor decision needed. |
| 7 | **Community moderation is thin.** The hide threshold (three reporters) can be abused with three accounts; there is no notification when someone responds; the author name is typed by the author. | Spam and harassment handling. | Bounded by limits and the admin queue; revisit with real usage. |
| 8 | **Data retention is undefined for business records.** Only technical rows are purged. | Legal exposure once real customers exist. | Business and legal decision. |
| 9 | **RS256 key rotation is manual** and signs everyone out; one signing key at a time. | Operational pain, not a vulnerability. | Add a second published key if rotation becomes routine. |
| 10 | **Large synthetic/demonstration data sets** (catalogue, inventory, planning, sourcing) must never be read as real. | Misleading reports. | Every internal screen labels them; keep it that way. |

## 2. What the review found and fixed on the way
* A refresh token could be used twice at once and mint two live sessions (atomic claim added, ten-at-once integration test).
* Product history order was undefined for entries written in the same instant (flaky test found by the fresh clone; V70 adds a tie-breaker sequence).
* 26 recommendation tests passed only on a machine with a git-ignored `.env` (found by the fresh clone; now hermetic).
* The AI service insisted on `JWT_SECRET` even in RS256 mode.
* The application accepted `prod` with the mock payment gateway (now refused at start-up).
* The backend Dockerfile listed only part of the modules (now the complete list).

## 3. Not reviewed or not covered
* Frontend accessibility beyond what the unit tests check; no manual mobile-layout pass.
* Offline scoring on a real phone over a network (emulated only, `e2e/cricket-ui.mjs`).
* The cricket rules not built: DLS, super over, penalty runs, overthrows; tournament entry-fee payments; live video; AI video highlights; Pro subscription; invitations to other clubs' teams; native app (all out of scope by decision).
* Held-out topic evaluation for the play tools: 9 of 12 decided correctly, one wrongly refused ("who won our last game"); recorded, not tuned.
* Real Gemini/Vertex runs for the new assistant tools (unit tests use a fake model).
* GCS media storage against a real bucket (fake server only); HEIC photo conversion depends on the browser.

## 4. Fresh-clone validation
See the results table at the end of this file (filled from `C:\dsv\SUMMARY.txt`).

| Run | Source | Commit | Backend `mvn -Pintegration-test test` | Frontend install, `tsc -b`, eslint, vitest (73 files, 952 tests), `vite build` | AI service `pytest` (unit, security, support, inventory, planning, engineering, sourcing) |
|---|---|---|---|---|---|
| 1 | `git clone` of GitHub, branch `feature/ground-booking` | b5a7f6f | pass | pass | pass |
| 2 | same | b5a7f6f | pass | pass | pass |
| 3 | same | b5a7f6f | pass | pass | pass |

Each run started from an empty directory (2026-12-04, 12:14 to 13:27). How it was run: a script clones, then runs the backend suite with Docker/Testcontainers, the frontend gate and the AI service tests, and records every exit code. Honest notes:
* Two earlier attempts on the previous commit (89beffc) failed and led to fixes: the harness had mis-quoted a Maven argument and `uv sync` could not reach files.pythonhosted.org (so `uv sync --offline` from the local cache is used, which means the Python dependency download itself is not re-proven by these runs); then real failures were found (flaky history order, 26 tests depending on a git-ignored `.env`) and fixed before the three passing runs. The passing runs are therefore the last three consecutive runs, not the only runs.
* Not part of the fresh-clone runs: the real-browser scripts (they need a running local stack; they were run on the working tree before the last two fixes: community, tournament and cricket journeys pass), the AI live/evaluation tests (need Gemini), the AI Docker image (network), and any deployment.
