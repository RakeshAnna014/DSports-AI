# Launch readiness: what is built, what is needed from the owner, how to run it

Written 2026-12-03. **Nothing in this document has been deployed or run against a real Google Cloud project or a real Razorpay account.** Everything below that touches those is built and unit/integration-tested against local fakes only.

## 1. What the owner must supply (nothing here can be created by the code)

| # | Needed | Why | Where it goes |
|---|---|---|---|
| 1 | **Google Cloud project** with billing, and the APIs Cloud Run, Cloud SQL Admin, Artifact Registry, Secret Manager, IAM Credentials, Compute (VPC) | hosting | repo variable `GCP_PROJECT_ID`, `GCP_REGION` |
| 2 | **Artifact Registry** Docker repository | image storage | `GCP_ARTIFACT_REPO` |
| 3 | **Cloud SQL for PostgreSQL 16 with the pgvector extension**, private IP, two databases `dsports` and `dsports_ai`, a user, one instance per environment (or one instance with separate databases for staging) | data | `DB_HOST`, `DB_NAME`, `DB_USER`; secrets `dsports-db-password-<env>`, `dsports-ai-database-url-<env>` |
| 4 | **VPC network and subnet** for Direct VPC egress so Cloud Run reaches the private database | database access | `GCP_VPC_NETWORK`, `GCP_VPC_SUBNET` |
| 5 | **Service accounts**: deployer (Cloud Run Admin, Artifact Registry Writer, Service Account User), backend runtime (Secret Accessor, Cloud SQL Client, Storage Object Admin on the media bucket), AI runtime (Secret Accessor, Vertex AI User) | least privilege | `GCP_DEPLOY_SERVICE_ACCOUNT`, `GCP_BACKEND_SERVICE_ACCOUNT`, `GCP_AI_SERVICE_ACCOUNT` |
| 6 | **Workload Identity Federation** pool and provider trusting this GitHub repository | deploy without a stored key | `GCP_WORKLOAD_IDENTITY_PROVIDER` |
| 7 | **GitHub environments** `staging` and `production`; on `production` add required reviewers; set `DEPLOY_ENABLED=true` in each when ready | approvals, variables | GitHub settings |
| 8 | **RSA signing key** (2048 bit or more), one per environment: `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out key.pem` (PKCS#8) | RS256 | secret `dsports-jwt-private-key-<env>` |
| 9 | **Razorpay account**: test key id/secret and a webhook secret for staging, live ones for production; webhook URL `https://<backend>/api/v1/payments/razorpay/webhook` with events `payment.authorized`, `payment.captured`, `order.paid` | real payments | secrets `dsports-razorpay-key-id-<env>`, `...-key-secret-<env>`, `...-webhook-secret-<env>` |
| 10 | **Decision: e-mail/SMS vendor** (and its credentials). Until chosen, notifications are logged (`console`) and not delivered | customer messages | `NOTIFICATION_PROVIDER` once an adapter exists |
| 11 | **AI service**: Vertex AI enabled in the project, `AI_CUSTOMER_HASH_KEY` (16+ bytes), the Tika URL (a separate service or sidecar), the AI database | assistant | secret `dsports-ai-customer-hash-key-<env>`, `AI_TIKA_URL` |
| 12 | **Media bucket** (private) for product photos, `MEDIA_STORAGE=gcs`, `MEDIA_GCS_BUCKET` | uploads survive restarts | env |
| 13 | **Domain names and TLS** (Cloud Run domain mapping or a load balancer) | public URL | outside the repository |
| 14 | **Business decisions**: retention of orders/payments/bookings/cases/matches, privacy notice and terms, refund policy text, GST/invoice details | legal | not code |

Not required for the local demo: none of the above. The default configuration is still mock gateway, HMAC secret, in-memory limits.

## 2. Configuration (names only; values come from the environment or Secret Manager)

| Setting | Values | Notes |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `local`, `prod` | `prod` refuses mock payments, disabled limits and a weak HMAC secret |
| `PAYMENT_GATEWAY` | `mock` (default), `razorpay` | |
| `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`, `RAZORPAY_BASE_URL` | | start-up fails in razorpay mode if a key is missing |
| `JWT_ALGORITHM` | `HS256` (default), `RS256` | |
| `JWT_SECRET` | 32+ bytes | HS256 only |
| `JWT_PRIVATE_KEY_PEM` | PKCS#8 PEM; `\n` written as two characters is accepted | RS256 only |
| `JWT_ISSUER`, `JWT_AUDIENCE` | default `dsports`, `dsports-api` | both services check them |
| `JWT_JWKS_URL` (AI service) | `https://<backend>/.well-known/jwks.json` | switches the AI service to RS256 only; `JWT_SECRET` is then not needed |
| `RATE_LIMIT_STORE` | `memory` (default), `postgres` | use `postgres` with more than one instance |
| `NOTIFICATION_PROVIDER` | `mock` (default), `console` | |
| `DB_HOST`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | | prod profile |
| `app.retention.*` | rate-limit idle `P1D`, outbox `P30D`, cron | `RetentionJob` |

## 3. Health checks
* Backend: `GET /actuator/health/liveness` and `/actuator/health/readiness` (probes enabled). Cloud Run uses readiness as the start-up probe (up to 3 minutes for migrations) and liveness afterwards.
* AI service: `GET /health` (cheap) and `GET /health/dependencies` (database, backend, Tika, model).
* Web app: `GET /` (static file).
* Smoke test at the end of every deploy: backend readiness, `/.well-known/jwks.json` contains keys, AI `/health`, web page loads.

## 4. Deploying (when the owner has done section 1)
1. Merge to `main` → `deploy-staging` builds three images tagged with the commit, deploys backend, AI service, web app, runs the smoke test.
2. Check staging by hand (log in, browse, hold a court, pay with a Razorpay **test** card, see the booking confirmed and the webhook arrive in the logs).
3. Tag `vX.Y.Z` on the tested commit → `deploy-production` waits for a reviewer, then deploys the same way.
4. Migrations run when the backend starts (Flyway, forward only, with its own lock). A revision that cannot migrate never becomes ready, so Cloud Run keeps the old revision serving.

## 5. Rolling back
* **Application:** `gcloud run services update-traffic dsports-backend-<env> --to-revisions <previous>=100` (same for the AI service and web app). Takes effect in seconds.
* **Database:** migrations are forward only; there are no down-migrations. A bad migration is fixed by a new migration. Before a release that adds a migration, take an on-demand Cloud SQL backup (`gcloud sql backups create`). Restoring a backup loses everything written since: it is a last resort, decided by a person.
* **Payments:** never roll back past a release that changed payment code without checking `payments` rows in `PROCESSING` first.

## 6. Cloud SQL notes
* pgvector must be enabled in `dsports_ai` (`CREATE EXTENSION vector`); `ai-service/db/init-ai-db.sql` shows the setup.
* Use private IP and Direct VPC egress; the application uses a plain Postgres URL (R2DBC for queries, JDBC for Flyway), not the Cloud SQL socket.
* Turn on automated backups and point-in-time recovery; set the maintenance window outside match times.
* The backend pool is sized for a handful of connections per instance; keep `max-instances × pool size` under the instance's connection limit.

## 7. Secrets
* Live only in Secret Manager; the services read them through `--set-secrets` and never log them (the logging and redaction tests cover the AI service; the Java side logs no key material).
* Rotate the Razorpay keys in the Razorpay dashboard, add a new secret version, redeploy. Rotate the RSA key: publish both public keys is **not** supported (one signing key at a time); rotating signs everyone out (refresh tokens remain valid but access tokens do not verify), so do it in a quiet period.

## 8. Incidents (first checks)
| Symptom | Look at |
|---|---|
| Payments stuck in `PROCESSING` | Razorpay dashboard for the order; webhook delivery log; `payments` row `gateway_reference`; the capture is idempotent, so replaying the webhook is safe |
| Everyone gets 401 | Wrong `JWT_ALGORITHM`/key after a deploy; `/.well-known/jwks.json` returns keys only in RS256 mode |
| Assistant says it cannot verify you | AI service `JWT_JWKS_URL` unreachable from the AI service, or issuer/audience differ |
| 429 for many people at once | Rate limit store: behind a proxy every client shares the proxy's address; set limits at the gateway or raise `RATE_LIMIT_AUTH_PER_MINUTE` knowingly |
| Backend never becomes ready | Cloud Run logs for the Flyway error (the previous revision keeps serving) |

## 9. Known limits (honest list)
* Razorpay was tested only against a local fake HTTP server; no real account, no Checkout form in the web app yet (the payment screen still uses the mock flow in the browser).
* No e-mail/SMS vendor; no notification is delivered outside the app.
* The Cloud Run workflows have never run; `actionlint` was not available, only YAML parsing was checked.
* The RS256 key rotation is manual with a sign-out.
* The Postgres rate limiter adds one database round trip to each limited request (login, register, refresh, ticket and community writes); fail-soft to per-instance counting if the database is down.
* Behind Cloud Run every client address is the proxy's, so per-address auth limits need a trusted-proxy setting that does not exist yet.
* Load test numbers: see [load-test.md](load-test.md). They come from one laptop against a local backend, not from Cloud Run.
