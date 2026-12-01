# ADR-021: Product photos uploaded by staff

Status: accepted (2026-12-01)

## Context
Non-technical staff (administrators and catalog managers) must add product photos from the browser. An upload is untrusted input: it can be a disguised file, a decompression bomb, a vector image with script, or a phone photo carrying the owner's location. Photos must work for products that come in several sizes, weights or colours, and the shop and the AI must read the same pictures.

## Decision
* **Accept JPEG and PNG only, decided from the file's first bytes.** Name and declared type are ignored. SVG and everything else is refused with a plain-language message.
* **Bounds before work:** 5 MB per file, 8 photos per set, and the pixel size read from the file header and checked (at most 6000 x 6000) *before* the picture is decoded. Only two pictures are decoded at the same time.
* **Re-encode every picture** through the JDK's own `ImageIO` (no new library) with no metadata, which removes EXIF/GPS and hidden chunks; the camera rotation flag is applied first. Three sizes are written: thumb, card, full. Opaque PNGs become JPEG; transparent PNGs stay PNG.
* **A storage port** (`MediaStorage`) with a local-folder adapter for development and a Google Cloud Storage adapter for production, chosen by `MEDIA_STORAGE`. Keys are random `<uuid>/<size>.<ext>` and every adapter refuses any other shape, so no path can be addressed. The cloud adapter speaks the documented JSON API over the existing non-blocking web client and is tested against a local fake server.
* **Read-only public delivery** by random id (`GET /api/media/{id}/{size}`), correct `Content-Type`, `nosniff`, one-year immutable cache. No other method exists on that path.
* **Photos belong to the product family** (all sizes/colours of one item) and a variant may have its own set that replaces the shared one for that variant. After each change the existing `product_images` list is rebuilt for every affected product, so the shop, the cart and the AI keep reading one place and need no change.
* **Every photo change is audited** in the product history in the same transaction as the change. A background job removes stored files that no record points to once they are older than an hour.
* **60 uploads per user per hour**, using the project's in-memory limiter.

## Alternatives considered
* *Store pictures in the database:* simpler backups, but it bloats the database and the read path; rejected.
* *Image-processing library (Thumbnailator, imgscalr, libvips):* nicer scaling, but a new native or third-party attack surface for untrusted input; the JDK is enough for three sizes.
* *Cloud storage client library:* full feature set and automatic credentials, but a large dependency tree; the three calls needed (put, get/delete, list) are small over HTTP.
* *Signed upload URLs straight to the bucket:* avoids the server in the data path, but then the server cannot sniff, re-encode or size-check the file; rejected for a security-first design.
* *Per-product photos only:* simpler, but staff would upload the same photo once per size.

## Consequences
* A photo of a draft is retrievable by anyone who knows its random id; the id is unguessable and the product page stays hidden until published.
* The upload limiter is per instance (documented in `docs/SECURITY.md`); a shared limiter is a launch-readiness item.
* Colour profiles are dropped on re-encode; photographs lose a little fidelity at JPEG quality 0.85.
* A photo uploaded for one size that should not be shared must be uploaded as that variant's own photo.
