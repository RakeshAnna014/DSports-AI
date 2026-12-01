"""Internal endpoints called by the DSports backend, never by a browser or a customer.

They are authenticated with a shared secret (AI_INTERNAL_SECRET, at least 32 characters, known only to the backend and this service),
are not part of the public API description, and refuse every call when the secret is not configured. Network-level isolation
(no public route to /internal on the gateway) is a deployment control on top of this, not a replacement for it.
"""
from __future__ import annotations

import hmac
import logging
import uuid

from fastapi import APIRouter, Depends, Header, Request

from app.config.settings import Settings, get_settings
from app.errors import ApiException

log = logging.getLogger(__name__)
router = APIRouter(prefix="/internal/v1", include_in_schema=False)


def require_internal_secret(settings: Settings = Depends(get_settings), x_internal_secret: str | None = Header(None)) -> None:
    configured = settings.internal_secret
    if configured is None:
        raise ApiException(403, "INTERNAL_API_DISABLED", "The internal API is not enabled.")
    supplied = (x_internal_secret or "").encode("utf-8")
    if not hmac.compare_digest(supplied, configured.get_secret_value().encode("utf-8")):
        raise ApiException(403, "FORBIDDEN", "Access denied.")


@router.post("/index/products/{product_id}", dependencies=[Depends(require_internal_secret)])
async def reindex_product(product_id: str, request: Request) -> dict:
    """Bring the product index in line with the catalog for one product (index it, or drop it when it is no longer published)."""
    try:
        pid = str(uuid.UUID(product_id))
    except ValueError:
        raise ApiException(422, "VALIDATION_ERROR", "product_id must be a UUID.") from None
    indexer = request.app.state.services.indexer
    if indexer is None:
        raise ApiException(503, "INDEX_UNAVAILABLE", "The product index is not available right now.")
    result = await indexer.index_one(pid)
    log.info("product index updated", extra={"product_id": pid, "result": result})
    return {"productId": pid, "result": result}
