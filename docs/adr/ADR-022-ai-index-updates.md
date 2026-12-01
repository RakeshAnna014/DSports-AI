# ADR-022: Keeping the AI product index in step with the catalog

Status: accepted (2026-12-01)

## Context
The AI service searches its own derived index (text and embedding per product). Until now the index was rebuilt only by a command, so a product staff published, edited or archived stayed wrong in the assistant until someone ran it. A draft or archived product must never be offered; a newly published one should be found within seconds.

## Decision
* **Event in the same transaction.** Publishing, editing, archiving and changing attributes write an outbox message `REINDEX_PRODUCT` in the same transaction as the change and its audit record (aggregate id `productId@timestamp`, so every change is its own message; the outbox's dedupe key would otherwise swallow all but the first).
* **The dispatcher calls the AI service** (`POST /internal/v1/index/products/{id}`), with retry and back-off from the existing outbox. The message names the product only.
* **The AI service decides.** `index_one` re-reads the public catalog: a product with a public page is (re)indexed, anything else (draft, archived, unknown) is removed. A replayed, late or wrong message therefore cannot publish a product or keep an archived one.
* **Shared secret** `AI_INTERNAL_SECRET` (at least 32 characters, environment only, constant-time comparison). The endpoint refuses every call when no secret is configured, is not in the API description and accepts no user token. The backend refuses to start with `AI_SERVICE_URL` set and a short secret; with no URL nothing is sent.
* The AI index still holds descriptive facts only; price and stock stay live reads.

## Alternatives considered
* *Poll the catalog from the AI service:* simple, but delays and wasted calls; rejected for an event we already have.
* *Send the product data in the event:* an extra trust path where a bad message could publish content; rejected.
* *User-token (JWT) authentication for the internal call:* needs a service account in the user store; a shared secret is simpler and sufficient for a private service-to-service call, with RS256/service identity as a launch-readiness item.

## Consequences
* Index freshness is near real time but not transactional: if the AI service is down, the outbox retries (up to the configured attempts) and failures are visible in the admin outbox list.
* The route must not be reachable from the internet: a deployment control (private ingress), not only the secret.
* Image and price changes do not trigger indexing because the index does not hold them.
