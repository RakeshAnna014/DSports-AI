// Live check, real stack (real backend, real AI service, real vector index, real model): the assistant sees a product only while it is published.
//   DRAFT -> not in the AI index and not offered by the assistant
//   PUBLISHED (a staff action in the backend) -> an outbox event reaches the AI service, the product is indexed, the assistant offers it
//   ARCHIVED -> removed from the index, the assistant no longer offers it
// Needs: backend :8080 and AI service :8090 started with the SAME AI_INTERNAL_SECRET (and AI_SERVICE_URL on the backend), Postgres in Docker.
// Everything created is removed by exact id. Usage: node product-reindex-live.mjs
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';

const API = 'http://127.0.0.1:8080';
const AI = 'http://127.0.0.1:8090';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const psql = (db, q) => execFileSync(DOCKER, ['exec', 'dsports-postgres', 'psql', '-U', 'dsports', '-d', db, '-tAc', q], { encoding: 'utf8' }).trim();
const sql = (q) => psql('dsports', q);
const emails = { admin: `ri-admin-${run}@example.com`, manager: `ri-manager-${run}@example.com` };
let failed = 0;
const check = (name, ok, detail = '') => { console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  ' + detail}`); if (!ok) failed++; };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function call(token, method, path, body, base = API) {
  const r = await fetch(base + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}
async function login(email) { const r = await call(null, 'POST', '/api/auth/login', { email, password: PASSWORD }); return { token: r.json.accessToken, id: r.json.userId }; }
async function until(label, probe, seconds = 40) {
  for (let i = 0; i < seconds; i++) { if (await probe()) return true; await sleep(1000); }
  return false;
}
const inIndex = (id) => psql('dsports_ai', `SELECT count(*) FROM product_index WHERE product_id = '${id}'`) === '1';
// Asked the way a shopper asks; the answer's product cards are the assistant's own search results.
async function assistantOffers(id, name) {
  const r = await call(null, 'POST', '/v1/chat', { message: `I want to buy a cricket bat, show me the ${name}` }, AI);
  return { status: r.json?.status, offered: JSON.stringify(r.json?.products ?? []).includes(id), shown: (r.json?.products ?? []).map((p) => p.name ?? p.productId ?? p.id) };
}

const created = [];
try {
  for (const e of Object.values(emails)) {
    const reg = await call(null, 'POST', '/api/auth/register', { email: e, password: PASSWORD, firstName: 'Test', lastName: 'Index' });
    if (reg.status !== 201) throw new Error(`register ${e}: ${reg.status}`);
  }
  sql(`INSERT INTO customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers WHERE email = '${emails.admin}'`);
  const admin = await login(emails.admin);
  await call(admin.token, 'POST', '/api/v1/admin/catalog-managers', { email: emails.manager });
  const manager = await login(emails.manager);

  check('the AI service is up', (await fetch(`${AI}/health`).then((r) => r.status).catch(() => 0)) === 200);
  const secretOk = await fetch(`${AI}/internal/v1/index/products/${crypto.randomUUID()}`, { method: 'POST' });
  check('the internal index endpoint refuses a caller without the secret', secretOk.status === 403, String(secretOk.status));
  check('and it is not in the public API description', !(await fetch(`${AI}/openapi.json`).then((r) => r.text()).catch(() => '')).includes('/internal/'));

  const sportId = (await call(manager.token, 'GET', '/api/admin/catalog/sports')).json?.find((x) => x.name === 'Cricket')?.id;
  const brandId = (await call(manager.token, 'GET', '/api/admin/catalog/brands')).json?.[0]?.id;
  const categoryId = (await call(manager.token, 'GET', '/api/admin/catalog/categories')).json?.find((x) => x.name === 'Bat')?.id;
  const name = `Zorblax Quantum Willow Bat ${run}`;
  const draft = await call(manager.token, 'POST', '/api/admin/catalog/products/draft', { name, description: 'A one-off bat made for the index check', brandId, categoryId, sportId, mrp: 4999, sellingPrice: 4499, startingStock: 4 });
  const id = draft.json?.product?.id; if (id) created.push(id);
  check('a draft is created', draft.status === 201, String(draft.status));

  // Edit the draft: staff change it, an index event is sent, and the AI must still not know it.
  await call(manager.token, 'PUT', `/api/admin/catalog/products/${id}`, { sku: draft.json.product.sku, name, slug: draft.json.product.slug, description: 'A one-off bat, edited while still a draft', brandId, categoryId, sportId });
  await sleep(6000);
  check('a draft is not in the AI index, even after it was edited', !inIndex(id));
  const asDraft = await assistantOffers(id, name);
  check('the assistant does not offer a draft', asDraft.status === 'ok' && !asDraft.offered, JSON.stringify(asDraft));

  await call(manager.token, 'PATCH', `/api/admin/catalog/products/${id}/publish`);
  check('publishing puts it in the AI index within seconds (outbox -> internal endpoint)', await until('indexed', () => inIndex(id)));
  const asPublished = await assistantOffers(id, name);
  check('the assistant now offers the published product', asPublished.status === 'ok' && asPublished.offered, JSON.stringify(asPublished));

  await call(manager.token, 'PATCH', `/api/admin/catalog/products/${id}/archive`);
  check('archiving removes it from the AI index', await until('removed', () => !inIndex(id)));
  const asArchived = await assistantOffers(id, name);
  check('the assistant no longer offers an archived product', asArchived.status === 'ok' && !asArchived.offered, JSON.stringify(asArchived));

  const events = sql(`SELECT status || ':' || count(*) FROM outbox_events WHERE event_type = 'REINDEX_PRODUCT' AND aggregate_id LIKE '${id}@%' GROUP BY status`);
  check('every index event was delivered (none failed)', events === `DONE:3`, events);
} catch (e) {
  console.log('FAIL  script error', e.message); failed++;
} finally {
  for (const id of created) {
    psql('dsports_ai', `DELETE FROM product_index WHERE product_id = '${id}'`);
    sql(`DELETE FROM outbox_events WHERE event_type = 'REINDEX_PRODUCT' AND aggregate_id LIKE '${id}@%'`);
    for (const t of ['catalog_audit_log', 'product_variants', 'product_tags', 'prices', 'inventory', 'product_images', 'product_attributes', 'product_media']) sql(`DELETE FROM ${t} WHERE product_id = '${id}'`);
    sql(`DELETE FROM products WHERE id = '${id}'`);
  }
  for (const e of Object.values(emails)) {
    sql(`DELETE FROM role_audit_log WHERE target_email = '${e}'`);
    sql(`DELETE FROM customer_roles WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`);
    try { sql(`DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customer_auth_providers WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customers WHERE email = '${e}'`); } catch { /* a throwaway account that is still referenced: leave it */ }
  }
  console.log(failed ? `${failed} check(s) FAILED` : 'all checks passed');
  process.exit(failed ? 1 : 0);
}
