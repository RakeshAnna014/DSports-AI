# Databases, migrations and data provenance

One PostgreSQL server (`pgvector/pgvector:pg16-trixie`, container `dsports-postgres`, port 5432) holds separate databases. **No service reads another service's database**: the AI service reaches commerce data only through Java's REST API.

| Database | Owner | Created by | Contents |
|---|---|---|---|
| `dsports` | Java backend | container init, then Flyway at backend start | commerce tables below |
| `dsports_ai` | AI service | `ai-service/db/init-ai-db.sql` (mounted into the container; runs only on a fresh volume, for an existing volume run it by hand as noted in `docker-compose.yml`), then the service's idempotent schema files at start | vectors, conversations, usage, `inv_*`, `eng_*`, `src_*`, `pln_*` |
| `dsports_ai_test`, `dsports_ai_src_test`, `dsports_ai_pln_test` | Python integration tests | created by hand or by `validate-all.sh` | **throwaway**: tests drop and recreate their tables. Never point a `*_TEST_DATABASE_URL` at `dsports_ai` |
| `dsports_e2e_val` | consolidated validation | `validate-all.sh` | disposable copy used for destructive checks |

## 1. Java database `dsports` (Flyway, forward-only, V1 to V69)

Migrations live in each module's `src/main/resources/db/migration` (one shared version sequence; `bootstrap` holds V33, V43 and V69). Flyway runs when the backend starts; there is no down-migration. Never drop `dsports`; use a throwaway database for destructive experiments.

| Module | Tables (migration) | Notes |
|---|---|---|
| identity | `customers`, `customer_roles`, `customer_auth_providers` (V1); `refresh_tokens` (V2); `customer_addresses` (V6); `shopper_profiles`, `shopper_active_profile` (V46) | roles are rows in `customer_roles`; no API assigns them |
| catalog | `sports`, `categories`, `brands` (V7); `products` (V11); `product_images` (V12); `product_attributes` (V39) | seeded V8–V10, V15, V41, V43 (multi-sport demo catalogue) |
| pricing | `prices` (V14) | seeded V17, V42 (INR prices) |
| inventory | `inventory` (V13); `inventory_reservations` (V32) | seeded V16; a reservation per order line |
| cart | `carts`, `cart_items` (V18) | status includes `COMPLETED` (V28) |
| order | `checkouts`, `checkout_items` (V19); `orders`, `order_items` (V21); `promotions`, `promotion_scopes`, `promotion_redemptions` (V47) | integrity constraints V34; order number from a sequence |
| payment | `payments`, `payment_audit` (V22); `refunds` (V35) | `PROCESSING` status V23; `payable_type` ORDER or BOOKING (V68, default ORDER, backfilled for payments whose `order_id` is a booking id) so a booking payment no longer borrows an order id (ADR-026) |
| shipment | `shipments`, `shipment_tracking` (V27) | constraints V36; one shipment per order |
| returns | `return_requests` (V40) | |
| review | `reviews`, `review_helpful_votes` (V24) | one review per customer and product (V37) |
| wishlist | `wishlists`, `wishlist_items` (V25) | |
| notification | `notifications`, `notification_templates` (V26) | unique per user, type and reference (V38); type constraint widened for booking notifications (V49) |
| cricket | `players`, `teams`, `team_members`, `player_claims` (V53) | phone unique per creator (`(created_by, phone)`), one linked player per customer, unique team name per creator (any case), one captain per team (partial unique index), one open claim per player and claimant; no foreign keys to other modules' tables (ADR-019) |
| cricket (career statistics) | `player_match_stats` (V58) | a PROJECTION of the log, one row per (match, player) for COMPLETED matches, replaced in the same transaction as the event that changes the match and rebuildable by `POST /api/v1/admin/cricket/stats/rebuild`; deliberately not append-only; the career is summed in code (`CareerStats.total`), tennis and leather kept apart by `ball_type`; CHECKs on ball type and non-negative figures |
| cricket (shot direction) | `ball_shots` (V59) | where a scoring ball went (x, y in thousandths of the field radius, CHECK inside the circle); own append-only table (UPDATE, DELETE, TRUNCATE refused); one shot per `(match_id, seq)`; no foreign key to `ball_events` (it would change the message of the TRUNCATE guard), an insert trigger checks the ball exists; display data only, never read by a rule, the snapshot or the fingerprint |
| cricket (scoring) | `ball_events`, `match_snapshots` (V55, V56, V57) | the log is append-only (triggers refuse UPDATE, DELETE and, from V56, TRUNCATE); `tapped_at` (V57, nullable) is when a scorer says they tapped an offline ball, display only, never later than `created_at` (CHECK), never read by a rule; unique `(match_id, seq)` and `(match_id, client_event_id)`; type CHECK lists the event kinds; the snapshot's seq equals the log's highest seq (checked by tests) |
| cricket (matches) | `matches`, `match_players` (the playing XIs, in batting order), `match_scorers` (V54) | two different teams; overs 1 to 100; toss winner and decision both set or both null; status CHECK lists the whole lifecycle; one match per venue booking (partial unique index, no foreign key to the ground module); a player in at most one side of a match and one batting position each |
| catalog (sports) | `sports.bookable` (V50, default false); Pickleball added | which catalogue sports can be booked as courts; the shop lists a bookable sport only once it has an active product (ADR-018) |
| identity (roles) | `role_audit_log` (V52) | append-only: who gave or removed a role, for whom and when, in the same transaction as the change; no foreign keys on purpose |
| support | `support_cases`, `support_case_messages`, `support_case_events` (V44, V45) | |
| ground | `venues`, `courts` (V51), `ground_blackouts`, `ground_bookings` and sequence `ground_booking_seq` (V48, reshaped by V51); the V48 `grounds` table is kept, unused | a venue has opening hours as `TIME` + a time zone; a court has `sport_ids UUID[]` (catalogue sports, no foreign key across modules, GIN index), its own slot length and prices; bookings and blackouts are UTC instants and carry `venue_id`, `court_id` and (bookings) `sport_id`; money is `NUMERIC(12,2)`; the `no_overlap_court` exclusion constraint (needs `btree_gist`) makes double booking of a court impossible whatever the sport; unique `(user_id, idempotency_key)` and unique court name per venue (any case); V51 turns each existing ground into a venue with one court (same ids); a booking is paid through `payments` with the booking id in `order_id` (ADR-017, ADR-018) |
| cricket (profile) | `players.public_profile` (V60, default true) | a player can hide their public statistics page |
| cricket (tournaments) | `tournaments`, `tournament_teams`, `tournament_fixtures` (V65) | a fixture points at a normal `matches` row; standings, leaders and awards are computed from scored matches, never stored; plain CREATE TABLE, so the append-only triggers on `ball_events` are untouched (ADR-023) |
| cricket (scorer invites) | `scorer_invites`, `scorer_invite_audit` (V66) | only a hash of the secret is stored; single use; expiry and revocation; every step audited (ADR-023) |
| community | `community_posts`, `community_responses`, `community_reports`, `follows` (V67) | posts expire; one response and one report per person per post; a response is readable only by the post's author; follows target a public team or a public player (ADR-025) |
| catalog (staff product tools) | `catalog_audit_log` (V61); `product_variants`, `product_tags` (V63); `product_media` (V64); prices widened to `NUMERIC(12,2)` (V62) | every staff change is audited in the same transaction; media bytes are in object storage, rows hold keys, sizes and alt text (ADR-021) |
| bootstrap (rate limits) | `rate_limit_counters` (V69) | one row per limiter key (`key`, `window_start`, `hits`), written by one atomic upsert when `RATE_LIMIT_STORE=postgres`; idle rows are deleted by `RetentionJob` after a day |
| bootstrap | `outbox_events` (V33) | transactional outbox: `status` PENDING / PROCESSING / DONE / FAILED, `attempts`, `last_error`, unique `(event_type, aggregate_id)`, partial index on due rows |

Relationships in one line: customer → cart → checkout → order (+items) → payment (→ refunds) and → shipment (→ tracking) and → return_requests; order items hold product snapshots (name, sku, price) so history survives catalogue changes; `inventory_reservations` link an order to stock until fulfilment or release.

## 2. AI database `dsports_ai`

Schemas are `CREATE TABLE IF NOT EXISTS` files executed at service start (`app/store/schema.sql`, `schema_rag.sql`, `app/inventory/schema_inventory.sql`, `app/engineering/schema_engineering.sql`, `app/sourcing/schema_sourcing.sql`, `app/planning/schema_planning.sql`, `app/support/schema_support_staff.sql`). Table lists per area are in [services/ai-platform.md](services/ai-platform.md); the `vector` extension is created by `schema_rag.sql`; vectors use `chunks` and `product_index` with HNSW cosine indexes at the configured dimension (`AI_EMBEDDING_DIM`, 768 for `text-embedding-005`). `ai_meta` records the embedding model and dimension; a change forces `reindex_required`.

## 3. Data provenance: what is live, imported, derived or synthetic

| Data | Where | Status |
|---|---|---|
| Catalogue, prices, stock levels | `dsports` | **Demonstration seed data** created by migrations (cricket first; V43 adds other sports). Real in the sense that the application serves it, but it is not a real business's catalogue or stock |
| Customers and orders in the development database | `dsports` | **Test-generated**: they come from the E2E and validation scripts (for example about 1.9 thousand orders over about ten distinct days at the 2026-10-14 audit). They are live records of this system, not real customers' purchases |
| Payments | `dsports` | Created through `MockPaymentGateway`; no real money movement |
| Product index, document chunks | `dsports_ai` | **Derived** (rebuildable) from the catalogue and the sample corpora (`corpus/`, `corpus_inventory/`, `corpus_support/`, all synthetic demonstration documents) |
| Inventory mart: demand history, stock positions, purchase orders, suppliers, events, regions | `dsports_ai.inv_*` | **Synthetic** (`POC_SYNTHETIC` / `POC_REFERENCE`, on every row) |
| Planning: online sales | `pln_sales_*` | **Imported** from Java's sales feed (`DSPORTS_LIVE`), short history |
| Planning: store network, store history, store stock | `pln_*` | **Synthetic** demonstration (`POC_SYNTHETIC`), labelled in the UI |
| Planning: forecasts, variances, recommendations | `pln_forecast*`, `pln_alloc_rec`, `pln_transfer_rec` | **Derived**; accuracy figures measured on synthetic history are not business accuracy |
| Sourcing records | `src_*` | each row has `provenance` (live external source, buyer entered, customer demand signal, demo, test, unknown); only live and buyer-entered rows count by default |
| Engineering logs | `eng_logs` | **Imported** real logs from this project's own services, plus one labelled **synthetic** incident |
| Conversations, pending actions, usage, audit | `dsports_ai` | operational records of the assistant |

Online orders and physical-store sales are different things: only online orders exist as real records; "store" sales in planning are synthetic. A real supplier quotation exists only where a buyer entered or verified it (`quote` provenance); a public listing is not a quotation; an AI estimate is labelled as one.

## 4. Backup, retention and cleanup
No backup, retention or deletion policy is defined (risk R8 in [security/THREAT-MODEL.md](security/THREAT-MODEL.md)). Conversations expire by TTL; audit and usage rows are kept indefinitely. Test and demonstration rows created by scripts are removed with `e2e/ai/planning_data.py --cleanup` and the data scripts' cleanup options; never run those against a database that holds data you want to keep.
