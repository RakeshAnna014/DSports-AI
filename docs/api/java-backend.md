# Java commerce backend REST API (Spring WebFlux, port 8080)

Generated from the running backend's /api-docs on 2026-12-04 (local profile).

Generated from the service's own OpenAPI document by `tools/docs/openapi_to_md.py` - 292 operations. Role rules are enforced in code (see the authorization matrix); the `Auth` column shows only whether the OpenAPI document declares a bearer requirement.

## Actuator

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/actuator` | Actuator root web endpoint | bearer | 200 |
| GET | `/actuator/health` | Actuator web endpoint 'health' | bearer | 200 |
| GET | `/actuator/health/{path}` | Actuator web endpoint 'health-path' | bearer | 200,404 |
| GET | `/actuator/info` | Actuator web endpoint 'info' | bearer | 200 |
| GET | `/actuator/metrics` | Actuator web endpoint 'metrics' | bearer | 200 |
| GET | `/actuator/metrics/{requiredMetricName}` | Actuator web endpoint 'metrics-requiredMetricName' | bearer | 200,404 |

## Addresses

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/customers/me/addresses` | List addresses | bearer | 200,401 |
| POST | `/api/customers/me/addresses` | Create address | bearer | 201,400,401 |
| DELETE | `/api/customers/me/addresses/{addressId}` | Delete address | bearer | 204,401,404 |
| PUT | `/api/customers/me/addresses/{addressId}` | Update address | bearer | 200,400,401,404 |
| PUT | `/api/customers/me/addresses/{addressId}/default` | Set default address | bearer | 200,401,404 |

## Admin

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/admin/catalog/brands` | List all brands | bearer | 200 |
| POST | `/api/admin/catalog/brands` | Create brand | bearer | 201,400,409 |
| GET | `/api/admin/catalog/brands/{id}` | Get brand by ID | bearer | 200,404 |
| PUT | `/api/admin/catalog/brands/{id}` | Update brand | bearer | 200,404 |
| POST | `/api/admin/catalog/brands/{id}/archive` | Archive brand | bearer | 200,404 |
| GET | `/api/admin/catalog/categories` | List all categories | bearer | 200 |
| POST | `/api/admin/catalog/categories` | Create category | bearer | 201,400,409 |
| GET | `/api/admin/catalog/categories/{id}` | Get category by ID | bearer | 200,404 |
| PUT | `/api/admin/catalog/categories/{id}` | Update category | bearer | 200,404 |
| POST | `/api/admin/catalog/categories/{id}/archive` | Archive category | bearer | 200,404 |
| GET | `/api/admin/catalog/products` | List all products | bearer | 200 |
| POST | `/api/admin/catalog/products` | Create product | bearer | 201,400,409 |
| GET | `/api/admin/catalog/products/{id}` | Get product by ID | bearer | 200,404 |
| PUT | `/api/admin/catalog/products/{id}` | Update product | bearer | 200,400,404 |
| PATCH | `/api/admin/catalog/products/{id}/archive` | Archive product | bearer | 200,404 |
| GET | `/api/admin/catalog/products/{id}/history` | Product change history | bearer | 200 |
| POST | `/api/admin/catalog/products/{id}/images` | Add product image | bearer | 201,400,404 |
| DELETE | `/api/admin/catalog/products/{id}/images/{imageId}` | Remove product image | bearer | 200,404 |
| PUT | `/api/admin/catalog/products/{id}/images/{imageId}/primary` | Set primary image | bearer | 200,404 |
| PATCH | `/api/admin/catalog/products/{id}/publish` | Publish product | bearer | 200,404,409 |
| GET | `/api/admin/catalog/sports` | List all sports | bearer | 200 |
| POST | `/api/admin/catalog/sports` | Create sport | bearer | 201,400,409 |
| GET | `/api/admin/catalog/sports/{id}` | Get sport by ID | bearer | 200,404 |
| PUT | `/api/admin/catalog/sports/{id}` | Update sport | bearer | 200,404 |
| POST | `/api/admin/catalog/sports/{id}/archive` | Archive sport | bearer | 200,404 |
| POST | `/api/admin/inventory` | Create inventory record | bearer | 201,400,409 |
| PATCH | `/api/admin/inventory/adjust` | Adjust inventory | bearer | 200,400,404 |
| PATCH | `/api/admin/inventory/release` | Release reservation | bearer | 200,400,404 |
| PATCH | `/api/admin/inventory/reorder-level` | Update reorder level | bearer | 200,400,404 |
| PATCH | `/api/admin/inventory/reserve` | Reserve inventory | bearer | 200,400,404 |
| PATCH | `/api/admin/inventory/stock-in` | Stock in | bearer | 200,400,404 |
| PATCH | `/api/admin/inventory/stock-out` | Stock out | bearer | 200,400,404 |
| GET | `/api/admin/inventory/{id}` | Get inventory by ID | bearer | 200,404 |
| POST | `/api/admin/prices` | Create price | bearer | 201,400,409 |
| GET | `/api/admin/prices/{id}` | Get price by ID | bearer | 200,404 |
| PUT | `/api/admin/prices/{id}` | Update price | bearer | 200,400,404 |
| POST | `/api/admin/prices/{id}/activate` | Activate price | bearer | 200,404,409 |
| POST | `/api/admin/prices/{id}/archive` | Archive price | bearer | 200,404,409 |
| POST | `/api/admin/prices/{id}/schedule` | Schedule price | bearer | 200,400,404 |
| GET | `/api/v1/admin/orders/{orderId}` | Get order details (Admin) | bearer | 200,401,403,404 |
| PUT | `/api/v1/admin/orders/{orderId}/status` | Update order status (Admin) | bearer | 200,400,401,403,404,409 |
| GET | `/api/v1/admin/sales/lines` | Sold order lines for sales planning (Admin) | bearer | 200 |

## Admin Outbox

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/outbox` | List outbox messages by status (default FAILED), newest first, at most 100 | bearer | 200 |
| POST | `/api/v1/admin/outbox/{id}/retry` | Re-queue a FAILED message for immediate delivery | bearer | 200 |

## Admin Refunds

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/payments/{paymentId}/refunds` | Refunds of a payment | bearer | 200 |
| POST | `/api/v1/admin/payments/{paymentId}/refunds` | Refund a payment now | bearer | 201 |
| GET | `/api/v1/admin/refunds` | List all refunds, newest first | bearer | 200 |
| POST | `/api/v1/admin/refunds/{refundId}/approve` | Approve and process a requested refund, or retry a FAILED / unconfirmed PROCESSING one | bearer | 200 |
| POST | `/api/v1/admin/refunds/{refundId}/reject` | Reject a requested refund | bearer | 200 |

## Admin Returns

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/returns` | All return requests | bearer | 200 |
| POST | `/api/v1/admin/returns/{id}/approve` | Approve a requested return | bearer | 200 |
| POST | `/api/v1/admin/returns/{id}/reject` | Reject a requested return | bearer | 200 |

## Authentication

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/auth/login` | Authenticate user | bearer | 200,401 |
| POST | `/api/auth/logout` | Logout | bearer | 204,401 |
| POST | `/api/auth/refresh` | Refresh access token | bearer | 200,401 |
| POST | `/api/auth/register` | Register new user | bearer | 201,409 |

## Bookings

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/bookings` | Hold a slot | bearer | 200,201,400,404,409,422 |
| GET | `/api/v1/bookings/{bookingId}` | Get one of my bookings | bearer | 200,403,404 |
| POST | `/api/v1/bookings/{bookingId}/cancel` | Cancel my booking | bearer | 200,403,404,409 |
| GET | `/api/v1/me/bookings` | My bookings | bearer | 200 |

## Catalog

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/catalog/brands` | List brands | bearer | 200 |
| GET | `/api/catalog/categories` | List categories | bearer | 200 |
| GET | `/api/catalog/products` | Search products | bearer | 200 |
| GET | `/api/catalog/products/{id}` | Get product | bearer | 200,404 |
| GET | `/api/catalog/products/{id}/variants` | Sizes, weights or colours of this product | bearer | 200 |
| GET | `/api/catalog/sports` | List sports | bearer | 200 |

## Catalog manager administration

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/catalog-managers` | List catalog managers | bearer | 200 |
| POST | `/api/v1/admin/catalog-managers` | Make a registered user a catalog manager | bearer | 200,201,403,404 |
| GET | `/api/v1/admin/catalog-managers/audit` | Audit log of catalog-manager changes | bearer | 200 |
| DELETE | `/api/v1/admin/catalog-managers/{userId}` | Remove the catalog-manager role | bearer | 204,404 |

## Checkout

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/checkout` | Create a new checkout | bearer | 201,400,401,404 |
| GET | `/api/v1/checkout/active` | Get active checkout | bearer | 200,401,404 |
| GET | `/api/v1/checkout/{checkoutId}` | Get checkout details | bearer | 200,401,404 |
| POST | `/api/v1/checkout/{checkoutId}/address` | Select shipping address | bearer | 200,400,401,404 |
| POST | `/api/v1/checkout/{checkoutId}/cancel` | Cancel checkout | bearer | 200,401,404 |
| POST | `/api/v1/checkout/{checkoutId}/delivery` | Select delivery method | bearer | 200,400,401,404 |
| POST | `/api/v1/checkout/{checkoutId}/validate` | Validate checkout | bearer | 200,400,401,404 |

## Checkout promotions

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| DELETE | `/api/v1/checkout/{checkoutId}/promotion` | Remove the applied promotion | bearer | 200 |
| POST | `/api/v1/checkout/{checkoutId}/promotion` | Apply a promotion code | bearer | 200,400,404,409 |
| GET | `/api/v1/checkout/{checkoutId}/promotions` | Offers for this checkout | bearer | 200,401,403,404 |

## Cricket career statistics

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/admin/cricket/stats/rebuild` | Rebuild every career row from the match logs (ADMIN) | bearer | 200 |
| GET | `/api/v1/players/{playerId}/stats` | A player's career statistics (no sign-in) | bearer | 200,304,404 |

## Cricket community

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/admin/community/posts/{postId}/hide` | Hide a post | bearer | 200 |
| POST | `/api/v1/admin/community/posts/{postId}/unhide` | Restore a hidden post | bearer | 200 |
| GET | `/api/v1/admin/community/reports` | Reported posts with their reports | bearer | 200 |
| GET | `/api/v1/community/feed` | Results and posts from the teams and players I follow | bearer | 200 |
| GET | `/api/v1/community/follows` | Who I follow | bearer | 200 |
| POST | `/api/v1/community/follows` | Follow a team or a player | bearer | 204 |
| DELETE | `/api/v1/community/follows/{type}/{targetId}` | Stop following | bearer | 204 |
| GET | `/api/v1/community/posts` | Open "Looking for" posts | bearer | 200 |
| POST | `/api/v1/community/posts` | Post what you are looking for | bearer | 201 |
| GET | `/api/v1/community/posts/mine` | My posts with the responses to them | bearer | 200 |
| DELETE | `/api/v1/community/posts/{postId}` | Close my post | bearer | 200 |
| POST | `/api/v1/community/posts/{postId}/report` | Report a post | bearer | 204 |
| POST | `/api/v1/community/posts/{postId}/respond` | Say you are interested | bearer | 204 |

## Cricket insights

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/public/players` | Find players with a public statistics page (no sign-in) | bearer | 200 |
| GET | `/api/v1/teams/{teamId}/head-to-head/{otherTeamId}` | Two teams against each other | bearer | 200 |
| GET | `/api/v1/teams/{teamId}/insights` | A team's record | bearer | 200 |

## Cricket matches

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/matches` | My matches | bearer | 200 |
| POST | `/api/v1/matches` | Create a match | bearer | 201,400,404,409 |
| GET | `/api/v1/matches/{matchId}` | Get a match for setup | bearer | 200 |
| PUT | `/api/v1/matches/{matchId}` | Change a match's settings | bearer | 200 |
| PUT | `/api/v1/matches/{matchId}/playing-xi` | Set one side's playing XI | bearer | 200,409 |
| POST | `/api/v1/matches/{matchId}/scorers` | Let a registered user score this match | bearer | 201 |
| DELETE | `/api/v1/matches/{matchId}/scorers/{userId}` | Remove a scorer | bearer | 200 |
| POST | `/api/v1/matches/{matchId}/toss` | Record the toss | bearer | 200 |

## Cricket players

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/players` | My players | bearer | 200 |
| POST | `/api/v1/players` | Add a guest player | bearer | 201,400,409 |
| GET | `/api/v1/players/claimable` | Guest profiles that might be me | bearer | 200 |
| GET | `/api/v1/players/claims/incoming` | Claims waiting for my decision | bearer | 200 |
| GET | `/api/v1/players/claims/mine` | My claims | bearer | 200 |
| POST | `/api/v1/players/claims/{claimId}/approve` | Approve a claim | bearer | 200 |
| POST | `/api/v1/players/claims/{claimId}/reject` | Reject a claim | bearer | 200 |
| POST | `/api/v1/players/me` | Create my own player profile | bearer | 200 |
| PUT | `/api/v1/players/me/public-profile` | Show or hide my public statistics page | bearer | 200 |
| GET | `/api/v1/players/{playerId}` | Get a player | bearer | 200 |
| PUT | `/api/v1/players/{playerId}` | Edit a player | bearer | 200 |
| POST | `/api/v1/players/{playerId}/claims` | Ask to claim a guest profile | bearer | 201,404,409 |

## Cricket public scorecards

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/matches/{matchId}/analytics` | A started match's charts and commentary (no sign-in) | bearer | 200,304,404 |
| GET | `/api/v1/matches/{matchId}/scorecard` | A started match's scorecard (no sign-in) | bearer | 200,304,404 |
| GET | `/api/v1/matches/{matchId}/summary-facts` | The facts of a started match (no sign-in) | bearer | 200 |
| GET | `/api/v1/public/matches/live` | Matches being played (no sign-in) | bearer | 200,400 |

## Cricket scorer invites

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/matches/{matchId}/scorer-invites` | Invite links of a match | bearer | 200 |
| POST | `/api/v1/matches/{matchId}/scorer-invites` | Make a scorer invite link | bearer | 201 |
| GET | `/api/v1/matches/{matchId}/scorer-invites/audit` | Who made, used, revoked or was refused an invite link | bearer | 200 |
| DELETE | `/api/v1/matches/{matchId}/scorer-invites/{inviteId}` | Revoke an invite link that has not been used | bearer | 200 |
| POST | `/api/v1/scorer-invites/redeem` | Use an invite link | bearer | 200 |

## Cricket scoring

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/matches/{matchId}/scoring` | The match as the scorer needs it | bearer | 200,403,404 |
| POST | `/api/v1/matches/{matchId}/scoring/commands` | Score one command | bearer | 200,409,422 |
| GET | `/api/v1/matches/{matchId}/scoring/engine-state` | Everything a phone needs to score offline | bearer | 200,403,404 |
| POST | `/api/v1/matches/{matchId}/scoring/shots` | Record where a scoring ball went (optional) | bearer | 204,409,422 |
| POST | `/api/v1/matches/{matchId}/scoring/undo` | Undo | bearer | 200 |

## Cricket scoring (admin)

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/admin/matches/{matchId}/scoring/unlock` | Unlock a locked match | bearer | 200 |

## Cricket teams

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/teams` | My teams | bearer | 200 |
| POST | `/api/v1/teams` | Create a team | bearer | 201,409 |
| GET | `/api/v1/teams/{teamId}` | Get a team with its members | bearer | 200,404 |
| PUT | `/api/v1/teams/{teamId}` | Rename a team or change its city | bearer | 200 |
| POST | `/api/v1/teams/{teamId}/archive` | Archive a team | bearer | 200 |
| PUT | `/api/v1/teams/{teamId}/captain` | Choose the captain | bearer | 200 |
| POST | `/api/v1/teams/{teamId}/members` | Add a player to a team | bearer | 201,404,409 |
| DELETE | `/api/v1/teams/{teamId}/members/{playerId}` | Remove a player from a team | bearer | 200 |

## Cricket tournaments

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/tournaments` | Tournaments | bearer | 200 |
| POST | `/api/v1/tournaments` | Create a tournament | bearer | 201 |
| GET | `/api/v1/tournaments/mine` | Tournaments I organise | bearer | 200 |
| GET | `/api/v1/tournaments/{id}` | A tournament with its teams | bearer | 200,404 |
| PUT | `/api/v1/tournaments/{id}` | Change a tournament's name, city or dates | bearer | 200 |
| GET | `/api/v1/tournaments/{id}/awards` | Player of the match and player of the tournament | bearer | 200 |
| POST | `/api/v1/tournaments/{id}/complete` | Finish a league | bearer | 200 |
| GET | `/api/v1/tournaments/{id}/fixtures` | Fixtures with their state and result | bearer | 200 |
| POST | `/api/v1/tournaments/{id}/fixtures` | Make the fixtures | bearer | 200 |
| POST | `/api/v1/tournaments/{id}/fixtures/{fixtureId}/decision` | Decide a knockout match that has no winner | bearer | 200 |
| GET | `/api/v1/tournaments/{id}/leaderboards` | Most runs, wickets and sixes; best strike rate and economy | bearer | 200 |
| POST | `/api/v1/tournaments/{id}/rounds/next` | Make the next knockout round | bearer | 200 |
| GET | `/api/v1/tournaments/{id}/table` | Points table with net run rate | bearer | 200 |
| POST | `/api/v1/tournaments/{id}/teams` | Add a team | bearer | 200 |
| DELETE | `/api/v1/tournaments/{id}/teams/{teamId}` | Remove a team | bearer | 200 |

## Customer Profile

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/customers/me` | Get customer profile | bearer | 200,401 |
| PUT | `/api/customers/me` | Update customer profile | bearer | 200,400,401 |

## Fulfilment console

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/fulfilment/orders` | Orders and shipments for the fulfilment console (ADMIN) | bearer | 200 |

## Ground owner administration

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/ground-owners` | List ground owners | bearer | 200 |
| POST | `/api/v1/admin/ground-owners` | Make a registered user a ground owner | bearer | 200,201,403,404 |
| GET | `/api/v1/admin/ground-owners/audit` | Audit log of ground-owner changes | bearer | 200 |
| DELETE | `/api/v1/admin/ground-owners/{userId}` | Remove the ground-owner role | bearer | 204,404 |

## Inventory

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/inventory` | Stock available for every stocked product, or for up to 50 products (?productIds=a,b,c) | bearer | 200 |
| GET | `/api/inventory/{productId}` | Stock available for a product (empty list when the product is not stocked) | bearer | 200 |

## Notifications

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/notifications` | Get notification history | bearer | 200,401 |
| GET | `/api/v1/notifications/{id}` | Get notification by ID | bearer | 200,401,404 |
| POST | `/api/v1/notifications/{id}/retry` | Retry a failed notification | bearer | 200,401,403,404,409 |

## Order Insights

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/insights/co-purchases` | Products bought together with a product | bearer | 200 |

## Orders

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/orders` | Get all orders for the authenticated user | bearer | 200,401 |
| POST | `/api/v1/orders` | Place a new order | bearer | 201,400,401,404,409 |
| GET | `/api/v1/orders/{orderId}` | Get order details | bearer | 200,401,403,404 |
| PUT | `/api/v1/orders/{orderId}/cancel` | Cancel an order | bearer | 200,400,401,403,404,409 |

## Payments

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/payments` | Authorize a payment for an order | bearer | 201,400,401,403,404,409 |
| GET | `/api/v1/payments/history` | Payment history of the authenticated user | bearer | 200,401 |
| GET | `/api/v1/payments/{paymentId}` | Get payment details | bearer | 200,401,403,404 |
| POST | `/api/v1/payments/{paymentId}/cancel` | Cancel an uncaptured payment | bearer | 200,401,403,404,409 |
| POST | `/api/v1/payments/{paymentId}/capture` | Capture an authorized payment | bearer | 200,401,403,404,409,502,504 |
| POST | `/api/v1/payments/{paymentId}/refund-requests` | Request a refund | bearer | 201,400,401,403,404,409 |
| GET | `/api/v1/payments/{paymentId}/refunds` | Refunds of one of the caller's payments | bearer | 200 |

## Pricing

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/prices` | List prices | bearer | 200 |
| GET | `/api/prices/{id}` | Get price by ID | bearer | 200,404 |

## Product Attributes

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| PUT | `/api/admin/catalog/products/{id}/attributes` | Replace the attributes of a product (admin) | bearer | 200 |
| GET | `/api/catalog/product-attributes` | Structured facts of every product, keyed by product id (one request for filters and listings) | bearer | 200 |
| GET | `/api/catalog/products/{id}/attributes` | Structured facts of a product (skill level, material, surface, ...) | bearer | 200 |

## Product bulk add

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/admin/catalog/products/bulk` | Check a CSV file, or add its products as drafts | bearer | 200 |
| GET | `/api/admin/catalog/products/bulk/template` | The CSV template | bearer | 200 |

## Product photos

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/admin/catalog/products/{productId}/media` | Photos of a product | bearer | 200 |
| POST | `/api/admin/catalog/products/{productId}/media` | Upload a photo | bearer | 201 |
| PUT | `/api/admin/catalog/products/{productId}/media/order` | Set the order of the photos | bearer | 200 |
| DELETE | `/api/admin/catalog/products/{productId}/media/{mediaId}` | Remove a photo | bearer | 204 |
| PATCH | `/api/admin/catalog/products/{productId}/media/{mediaId}` | Change a photo's description or make it the main photo | bearer | 200 |

## Product pictures

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/media/{id}` | A product picture (full size) | bearer | 200 |
| GET | `/api/media/{id}/{size}` | A product picture in one size | bearer | 200 |

## Product wizard

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/admin/catalog/products/draft` | Create a draft product with its price and starting stock | bearer | 201 |
| GET | `/api/admin/catalog/products/overview` | Product list for staff | bearer | 200 |
| GET | `/api/admin/catalog/products/sku-suggestion` | Suggest an unused SKU from the product name and variant | bearer | 200 |
| POST | `/api/admin/catalog/products/{id}/duplicate` | Copy a product as a new draft | bearer | 201 |
| GET | `/api/admin/catalog/products/{id}/price` | The live price and MRP of a product | bearer | 200 |
| PUT | `/api/admin/catalog/products/{id}/price` | Change the price and MRP of a product | bearer | 200 |
| GET | `/api/admin/catalog/products/{id}/tags` | Search tags of a product | bearer | 200 |
| PUT | `/api/admin/catalog/products/{id}/tags` | Replace the search tags of a product | bearer | 200 |
| GET | `/api/admin/catalog/products/{id}/variants` | All variants of this product's family | bearer | 200 |
| POST | `/api/admin/catalog/products/{id}/variants` | Add another size, weight or colour of a product | bearer | 201 |

## Returns

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/orders/{orderId}/returns/eligibility` | Return eligibility of a product in one of my orders | bearer | 200 |
| GET | `/api/v1/returns` | My return requests | bearer | 200 |
| POST | `/api/v1/returns` | Request a return | bearer | 201 |
| GET | `/api/v1/returns/{id}` | One of my return requests | bearer | 200 |

## Reviews

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/reviews` | Create a review | bearer | 201,400,401,409 |
| POST | `/api/v1/reviews/admin/{id}/moderate` | Moderate a review | bearer | 200,403,404 |
| GET | `/api/v1/reviews/eligibility` | Can the current customer review this product? | bearer | 200 |
| GET | `/api/v1/reviews/product/{productId}` | Get product reviews | bearer | 200,404 |
| GET | `/api/v1/reviews/product/{productId}/summary` | Get rating summary | bearer | 200 |
| GET | `/api/v1/reviews/{id}` | Get review by ID | bearer | 200,401,404 |
| PUT | `/api/v1/reviews/{id}` | Update a review | bearer | 200,401,403,404 |
| POST | `/api/v1/reviews/{id}/helpful` | Mark review as helpful | bearer | 200,401,404,409 |

## Security

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/.well-known/jwks.json` | Public keys for verifying access tokens | bearer | 200 |

## Shipments

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/shipments` | Create the shipment for a paid order (admin) | bearer | 200,400,403,404 |
| PUT | `/api/v1/shipments/admin/{id}/status` | Update shipment status | bearer | 200,403,404 |
| GET | `/api/v1/shipments/by-order/{orderId}` | Shipment and tracking history of one of the caller's orders | bearer | 200,403,404 |
| GET | `/api/v1/shipments/track/{trackingNumber}` | Track shipment by tracking number | bearer | 200,404 |
| GET | `/api/v1/shipments/{id}` | Get shipment by ID | bearer | 200,401,404 |
| POST | `/api/v1/shipments/{id}/courier` | Assign courier to shipment | bearer | 200,403,404 |

## Shopper Profiles

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/customers/me/family-profiles` | Add a family profile | bearer | 201 |
| DELETE | `/api/customers/me/family-profiles/{id}` | Delete a family profile and all preferences stored for it | bearer | 204 |
| PUT | `/api/customers/me/family-profiles/{id}` | Rename / change the age band of a family profile | bearer | 200 |
| GET | `/api/customers/me/profiles` | The account's profiles (own + family) and which one is active | bearer | 200 |
| GET | `/api/customers/me/profiles/active` | The active profile with its preferences | bearer | 200 |
| PUT | `/api/customers/me/profiles/active` | Switch the active profile | bearer | 200 |
| GET | `/api/customers/me/profiles/{id}` | One profile with its preferences | bearer | 200 |
| DELETE | `/api/customers/me/profiles/{id}/preferences` | Reset a profile's preferences | bearer | 200 |
| PUT | `/api/customers/me/profiles/{id}/preferences` | Replace a profile's preferences | bearer | 200 |

## Shopping Cart

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| DELETE | `/api/v1/cart` | Clear cart | bearer | 200,401,404 |
| GET | `/api/v1/cart` | Get current user's active cart | bearer | 200,401,404 |
| POST | `/api/v1/cart/items` | Add item to cart | bearer | 200,400,401,404,409 |
| DELETE | `/api/v1/cart/items/{itemId}` | Remove item from cart | bearer | 200,401,404 |
| PUT | `/api/v1/cart/items/{itemId}` | Update cart item quantity | bearer | 200,400,401,404,409 |

## Support Cases

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/support/cases` | My support cases | bearer | 200 |
| POST | `/api/v1/support/cases` | Open a support case | bearer | 200 |
| GET | `/api/v1/support/cases/{ref}` | One of my support cases | bearer | 200 |
| POST | `/api/v1/support/cases/{ref}/escalate` | Ask for a human to handle my case | bearer | 200 |
| POST | `/api/v1/support/cases/{ref}/messages` | Add a message to my case | bearer | 200 |
| POST | `/api/v1/support/cases/{ref}/reopen` | Reopen my resolved case | bearer | 200 |

## Support Staff

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/support/staff/analytics` | Support analytics derived from the persisted cases | bearer | 200 |
| GET | `/api/v1/support/staff/cases` | Search support cases | bearer | 200 |
| GET | `/api/v1/support/staff/cases/{ref}` | A case with internal notes, evidence, priority reasons and the full history | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/assign` | Take a case and/or set its queue | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/notes` | Add an internal note (never visible to the customer) | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/priority` | Change the priority | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/replies` | Reply to the customer (visible on their case) | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/resolve` | Resolve a case with an outcome and a note | bearer | 200 |
| POST | `/api/v1/support/staff/cases/{ref}/status` | Change the status | bearer | 200 |
| GET | `/api/v1/support/staff/report` | Ticket report for a period | bearer | 200 |

## Venue administration

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/admin/venues` | List venues | bearer | 200 |
| POST | `/api/v1/admin/venues` | Create a venue | bearer | 201,400,403,409 |
| GET | `/api/v1/admin/venues/{venueId}` | Get a venue I manage | bearer | 200,403,404 |
| PUT | `/api/v1/admin/venues/{venueId}` | Edit a venue | bearer | 200,403,404,409 |
| GET | `/api/v1/admin/venues/{venueId}/blackouts` | A venue's blackouts | bearer | 200 |
| POST | `/api/v1/admin/venues/{venueId}/blackouts` | Add a blackout | bearer | 201,403,409 |
| POST | `/api/v1/admin/venues/{venueId}/courts` | Add a court | bearer | 201,400,403,409,422 |
| PUT | `/api/v1/admin/venues/{venueId}/courts/{courtId}` | Edit a court | bearer | 200,403,404,409,422 |

## Venue owner

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| POST | `/api/v1/owner/bookings/{bookingId}/cancel` | Cancel a booking at my venue | bearer | 200,403,409 |
| POST | `/api/v1/owner/bookings/{bookingId}/no-show` | Mark a booking as a no-show | bearer | 200,403,409 |
| GET | `/api/v1/owner/venues` | List venues | bearer | 200 |
| POST | `/api/v1/owner/venues` | Create a venue | bearer | 201,400,403,409 |
| GET | `/api/v1/owner/venues/{venueId}` | Get a venue I manage | bearer | 200,403,404 |
| PUT | `/api/v1/owner/venues/{venueId}` | Edit a venue | bearer | 200,403,404,409 |
| GET | `/api/v1/owner/venues/{venueId}/blackouts` | A venue's blackouts | bearer | 200 |
| POST | `/api/v1/owner/venues/{venueId}/blackouts` | Add a blackout | bearer | 201,403,409 |
| GET | `/api/v1/owner/venues/{venueId}/bookings` | Bookings at one of my venues | bearer | 200,403 |
| POST | `/api/v1/owner/venues/{venueId}/courts` | Add a court | bearer | 201,400,403,409,422 |
| PUT | `/api/v1/owner/venues/{venueId}/courts/{courtId}` | Edit a court | bearer | 200,403,404,409,422 |

## Venues

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| GET | `/api/v1/venues` | Search venues | bearer | 200,400 |
| GET | `/api/v1/venues/{venueId}` | Get a venue | bearer | 200,404 |
| GET | `/api/v1/venues/{venueId}/courts/{courtId}/slots` | Slots of a court on a day | bearer | 200,400,404 |

## Wishlist

| Method | Path | Summary | Auth | Responses |
|---|---|---|---|---|
| DELETE | `/api/v1/wishlist` | Clear wishlist | bearer | 200,401,404 |
| GET | `/api/v1/wishlist` | Get current user's wishlist | bearer | 200,401,404 |
| GET | `/api/v1/wishlist/count` | Get wishlist item count | bearer | 200,401,404 |
| POST | `/api/v1/wishlist/items` | Add item to wishlist | bearer | 200,400,401,404,409 |
| DELETE | `/api/v1/wishlist/items/{itemId}` | Remove item from wishlist | bearer | 200,401,404 |
| POST | `/api/v1/wishlist/items/{itemId}/move-to-cart` | Move wishlist item to cart | bearer | 200,401,404 |

