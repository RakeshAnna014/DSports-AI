"""index_one / remove: the catalog is the authority. A product with no public detail page (draft, archived, unknown) is dropped from the index."""
from __future__ import annotations

import asyncio
import uuid

from app.rag.products import ProductIndexer
from app.shop.catalog import ProductFacts


class FakePool:
    def __init__(self, existing: dict | None = None):
        self.rows = dict(existing or {})          # product_id -> content_hash
        self.executed: list[tuple[str, tuple]] = []

    async def fetchrow(self, sql, product_id):
        h = self.rows.get(product_id)
        return None if h is None else {"content_hash": h, "has_embedding": True}

    async def execute(self, sql, *args):
        self.executed.append((sql.split()[0], args))
        if sql.startswith("INSERT"):
            self.rows[args[0]] = args[9]
            return "INSERT 0 1"
        if sql.startswith("DELETE"):
            return "DELETE 1" if self.rows.pop(args[0], None) is not None else "DELETE 0"
        raise AssertionError(sql)


class FakeStore:
    def __init__(self, pool): self.pool = pool


class FakeCatalog:
    def __init__(self, products): self.products = products

    async def detail(self, product_id, token=None): return self.products.get(product_id)


class FakeEmbedder:
    model = "fake-embedding"

    def __init__(self): self.calls = 0

    async def embed_documents(self, texts):
        self.calls += 1
        return [[0.1, 0.2, 0.3] for _ in texts]


def facts(pid, name="Willow Bat"):
    return ProductFacts(product_id=pid, sku="BAT-1", name=name, brand="DSports", category="Bats", sport="Cricket", description="A light bat")


def make(products, existing=None):
    pool, embedder = FakePool(existing), FakeEmbedder()
    return ProductIndexer(FakeStore(pool), FakeCatalog(products), embedder), pool, embedder


def run(coro):
    return asyncio.run(coro)


def test_a_published_product_is_indexed():
    pid = str(uuid.uuid4())
    indexer, pool, embedder = make({pid: facts(pid)})
    assert run(indexer.index_one(pid)) == "indexed"
    assert pid in pool.rows and embedder.calls == 1


def test_an_unchanged_product_is_not_embedded_again():
    pid = str(uuid.uuid4())
    indexer, pool, embedder = make({pid: facts(pid)})
    run(indexer.index_one(pid))
    assert run(indexer.index_one(pid)) == "unchanged"
    assert embedder.calls == 1


def test_an_edited_product_is_indexed_again():
    pid = str(uuid.uuid4())
    catalog = {pid: facts(pid)}
    indexer, pool, embedder = make(catalog)
    run(indexer.index_one(pid))
    catalog[pid] = facts(pid, "Willow Bat Pro")
    assert run(indexer.index_one(pid)) == "indexed"
    assert embedder.calls == 2


def test_a_product_the_catalog_no_longer_shows_is_removed():
    pid = str(uuid.uuid4())
    catalog = {pid: facts(pid)}
    indexer, pool, _ = make(catalog)
    run(indexer.index_one(pid))
    catalog.clear()                                            # archived: the public detail page is gone
    assert run(indexer.index_one(pid)) == "removed"
    assert pid not in pool.rows


def test_a_draft_or_unknown_product_is_never_indexed():
    pid = str(uuid.uuid4())
    indexer, pool, embedder = make({})
    assert run(indexer.index_one(pid)) == "removed"
    assert pool.rows == {} and embedder.calls == 0
    assert all(kind == "DELETE" for kind, _ in pool.executed)


def test_remove_reports_whether_anything_was_deleted():
    pid = str(uuid.uuid4())
    indexer, pool, _ = make({pid: facts(pid)}, existing={pid: "h"})
    assert run(indexer.remove(pid)) is True
    assert run(indexer.remove(pid)) is False
