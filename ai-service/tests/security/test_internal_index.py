"""The internal index-update endpoint: refused without the shared secret, invisible in the public API description, never reachable with a user token."""
from __future__ import annotations

import uuid

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import create_app
from tests.conftest import make_settings, make_token

SECRET = "internal-secret-internal-secret-0123456789"
URL = "/internal/v1/index/products/{}"


class RecordingIndexer:
    def __init__(self): self.calls = []

    async def index_one(self, product_id):
        self.calls.append(product_id)
        return "indexed"


def client_with(secret=SECRET, indexer=True):
    kwargs = {"AI_INTERNAL_SECRET": secret} if secret is not None else {}
    c = TestClient(create_app(make_settings(**kwargs)), raise_server_exceptions=False)
    return c


def test_without_a_configured_secret_every_call_is_refused_even_with_a_header():
    with client_with(secret=None) as c:
        pid = str(uuid.uuid4())
        for headers in ({}, {"X-Internal-Secret": SECRET}, {"X-Internal-Secret": ""}):
            r = c.post(URL.format(pid), headers=headers)
            assert r.status_code == 403 and r.json()["code"] == "INTERNAL_API_DISABLED"


def test_a_missing_or_wrong_secret_is_refused_and_nothing_is_indexed():
    with client_with() as c:
        indexer = RecordingIndexer()
        c.app.state.services.indexer = indexer
        pid = str(uuid.uuid4())
        for headers in ({}, {"X-Internal-Secret": "wrong"}, {"X-Internal-Secret": SECRET[:-1]}, {"X-Internal-Secret": SECRET + "x"}, {"x-internal-secret": ""}):
            r = c.post(URL.format(pid), headers=headers)
            assert r.status_code == 403 and r.json()["code"] == "FORBIDDEN", headers
            assert SECRET not in r.text
        assert indexer.calls == []


def test_a_user_token_never_opens_the_internal_endpoint():
    with client_with() as c:
        indexer = RecordingIndexer()
        c.app.state.services.indexer = indexer
        for roles in (("CUSTOMER",), ("CUSTOMER", "ADMIN")):
            r = c.post(URL.format(uuid.uuid4()), headers={"Authorization": "Bearer " + make_token(roles=roles)})
            assert r.status_code == 403
        assert indexer.calls == []


def test_the_right_secret_indexes_exactly_the_named_product():
    with client_with() as c:
        indexer = RecordingIndexer()
        c.app.state.services.indexer = indexer
        pid = str(uuid.uuid4())
        r = c.post(URL.format(pid), headers={"X-Internal-Secret": SECRET})
        assert r.status_code == 200 and r.json() == {"productId": pid, "result": "indexed"}
        assert indexer.calls == [pid]


def test_a_malformed_id_is_a_422_and_a_missing_index_is_a_503_never_a_500():
    with client_with() as c:
        h = {"X-Internal-Secret": SECRET}
        assert c.post(URL.format("not-a-uuid"), headers=h).status_code == 422
        assert c.post(URL.format("../../etc/passwd"), headers=h).status_code in (404, 422)
        assert c.post(URL.format(uuid.uuid4()), headers=h).status_code == 503          # no database in unit tests, so no indexer


def test_the_endpoint_is_not_in_the_public_api_description_and_only_post_exists():
    with client_with() as c:
        assert not any(p.startswith("/internal") for p in c.app.openapi()["paths"])
        assert c.get(URL.format(uuid.uuid4()), headers={"X-Internal-Secret": SECRET}).status_code == 405


def test_the_secret_must_be_long_enough_and_is_never_shown():
    with pytest.raises(ValidationError):
        make_settings(AI_INTERNAL_SECRET="too-short")
    assert make_settings(AI_INTERNAL_SECRET="").internal_secret is None
    settings = make_settings(AI_INTERNAL_SECRET=SECRET)
    assert SECRET not in repr(settings) and SECRET not in str(settings.public_view())
