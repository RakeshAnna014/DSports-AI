# Catalog module (`dsports-catalog`)

Sports, categories, brands, products, images and product attributes; the public read side used by the storefront and the AI service.

| | |
|---|---|
| API | public `GET /api/catalog/**`; admin `/api/admin/catalog/**` (ADMIN) |
| Controllers | PublicCatalogController, AdminCatalogController, ProductAttributeController |
| Tables | `sports`, `categories`, `brands`, `products`, `product_images`, `product_attributes` (V7, V11, V12, V39; seed data V8-V10, V15, V41, V43), `catalog_audit_log` (V61), `product_variants`, `product_tags` (V63), `product_media` (V64) |
| Layout | `domain` (no framework imports) / `application` (use cases, ports) / `infrastructure` (R2DBC adapters, configuration) / `interfaces` (controllers, DTOs); wired in `bootstrap/.../config` |
| Tests | 17 Java test file(s) under `src/test`; integration tests need Docker (`mvn -B -o test -Pintegration-test -Dapi.version=1.44`) |

## Product photos (`com.dsports.catalog.media`)
Staff upload photos for a product (`/api/admin/catalog/products/{id}/media`, ADMIN and CATALOG_MANAGER); customers and the AI read them from `GET /api/media/{id}/{thumb|card|full}`.
* **Accepted:** JPEG and PNG only, decided from the file's first bytes (never the name or declared type); SVG and everything else is refused. At most 5 MB per file, 6000 x 6000 pixels (read from the header *before* decoding, so a small file that expands hugely is refused cheaply) and 8 photos per set.
* **Processed:** decoded and written again with no metadata, so EXIF/GPS/owner text and hidden chunks are gone; the camera's rotation flag is applied first. Three sizes (thumb 200, card 600, full 1600 px longest side, never enlarged). Opaque PNGs are stored as JPEG, transparent PNGs stay PNG. JDK ImageIO only, no new library.
* **Stored:** behind the `MediaStorage` port under random keys `<uuid>/<size>.<ext>`; a key of any other shape is refused by every adapter (no path can be addressed). `MEDIA_STORAGE=local` (default, `MEDIA_LOCAL_DIR`) or `gcs` (`MEDIA_GCS_BUCKET`, token from the Cloud Run service account; tested against a local fake server, never against a real bucket).
* **Served:** read-only, by random id, correct `Content-Type`, `X-Content-Type-Options: nosniff`, one-year immutable cache. A photo of a draft is reachable by anyone who knows its random id (it is unguessable, and the product page itself stays hidden until published).
* **Family:** a photo belongs to the product's family and shows for every size/weight/colour; a variant may have its own photos, which replace the shared ones for that variant only. One main photo per set, order, and a description (alt text, 200 characters).
* **Shop list:** after every change the product's `product_images` list is rebuilt from the effective photos (main first), so the shop, the cart and the AI read the same pictures. Pictures entered earlier as plain web addresses stay until the first photo is uploaded.
* **Limits:** 60 uploads per user per hour (in memory, per instance, like the other limiters); two pictures are decoded at a time.
* **Audit:** every add, remove, main-photo change, description and order change is in the product history, written in the same transaction as the change.
* **Cleanup:** `OrphanMediaCleanupJob` removes stored files that no record points to once they are older than `MEDIA_ORPHAN_GRACE` (1 hour).

## Business rules
* Public endpoints return only ACTIVE products; archiving is a state change, not a delete.
* Seed data is demonstration data (cricket first; V43 adds other sports).

## More
Service guide: [docs/services/java-backend.md](../../docs/services/java-backend.md). Endpoint reference: [docs/api/java-backend.md](../../docs/api/java-backend.md). Database: [docs/DATABASE.md](../../docs/DATABASE.md). Authorization: [docs/security/AUTHORIZATION-MATRIX.md](../../docs/security/AUTHORIZATION-MATRIX.md).
