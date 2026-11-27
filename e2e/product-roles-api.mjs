// Real-stack check (real Java backend + real local database, no browser): what a CATALOG_MANAGER can and cannot do over HTTP with a real token.
// The only SQL is the documented one-off first administrator; the manager is made through the real admin API. Everything the script creates is removed again by exact id.
// Usage: node product-roles-api.mjs
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';

const API = 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', 'dsports-postgres', 'psql', '-U', 'dsports', '-d', 'dsports', '-tAc', q], { encoding: 'utf8' }).trim();
const emails = { admin: `pr-admin-${run}@example.com`, manager: `pr-manager-${run}@example.com`, customer: `pr-cust-${run}@example.com` };
let failed = 0;
const check = (name, ok, detail = '') => { console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  ' + detail}`); if (!ok) failed++; };

async function call(token, method, path, body) {
  const r = await fetch(API + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}
async function account(email) {
  const reg = await call(null, 'POST', '/api/auth/register', { email, password: PASSWORD, firstName: 'Test', lastName: 'Role' });
  if (reg.status !== 201) throw new Error(`register ${email}: ${reg.status}`);
}
async function login(email) {
  const r = await call(null, 'POST', '/api/auth/login', { email, password: PASSWORD });
  return { token: r.json.accessToken, id: r.json.userId };
}

const created = [];
try {
  for (const e of Object.values(emails)) await account(e);
  sql(`INSERT INTO customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers WHERE email = '${emails.admin}'`);
  const admin = await login(emails.admin);
  const customer = await login(emails.customer);

  const grant = await call(admin.token, 'POST', '/api/v1/admin/catalog-managers', { email: emails.manager });
  check('administrator gives the catalog-manager role (real API)', grant.status === 201, grant.status);
  const manager = await login(emails.manager);

  const sportId = (await call(manager.token, 'GET', '/api/admin/catalog/sports')).json?.[0]?.id;
  const brandId = (await call(manager.token, 'GET', '/api/admin/catalog/brands')).json?.[0]?.id;
  const categoryId = (await call(manager.token, 'GET', '/api/admin/catalog/categories')).json?.[0]?.id;
  check('manager can read sports, brands and categories for the dropdowns', !!(sportId && brandId && categoryId));

  // Forbidden for the manager: payments, refunds, orders, users/roles, inventory adjustments, prices, sports changes, outbox.
  const forbidden = [
    ['GET', '/api/v1/admin/refunds'], ['POST', `/api/v1/admin/payments/${crypto.randomUUID()}/refunds`, {}], ['GET', '/api/v1/admin/orders'],
    ['GET', '/api/v1/admin/returns'], ['GET', '/api/v1/admin/ground-owners'], ['POST', '/api/v1/admin/ground-owners', { email: emails.customer }],
    ['GET', '/api/v1/admin/catalog-managers'], ['POST', '/api/v1/admin/catalog-managers', { email: emails.customer }],
    ['PATCH', '/api/admin/inventory/adjust', {}], ['PATCH', '/api/admin/inventory/stock-in', {}], ['POST', '/api/admin/prices', {}],
    ['POST', '/api/admin/catalog/sports', { name: 'x' }], ['POST', '/api/admin/catalog/brands', { name: 'x' }], ['GET', '/api/v1/admin/outbox'], ['GET', '/api/v1/admin/fulfilment'],
  ];
  for (const [m, p, b] of forbidden) {
    const r = await call(manager.token, m, p, b);
    check(`manager gets 403 on ${m} ${p.replace(/[0-9a-f-]{36}/, '{id}')}`, r.status === 403, r.status);
  }
  // Customer gets nothing from the product routes; anonymous gets 401.
  check('customer gets 403 on the product list', (await call(customer.token, 'GET', '/api/admin/catalog/products')).status === 403);
  check('anonymous gets 401 on the product list', (await call(null, 'GET', '/api/admin/catalog/products')).status === 401);

  // Allowed for the manager: the wizard with price, MRP and starting stock; audited; invisible until published.
  const draft = await call(manager.token, 'POST', '/api/admin/catalog/products/draft', { name: `Role check bat ${run}`, description: 'temporary', brandId, categoryId, sportId, variantLabel: 'Size 5', mrp: 1500, sellingPrice: 1299, startingStock: 12 });
  check('manager creates a draft with price and starting stock', draft.status === 201, draft.status);
  const id = draft.json?.product?.id; if (id) created.push(id);
  check('MRP below the price is refused', (await call(manager.token, 'POST', '/api/admin/catalog/products/draft', { name: `Role check bad ${run}`, brandId, categoryId, sportId, mrp: 100, sellingPrice: 200, startingStock: 1 })).status === 400);
  check('draft is not visible to anonymous visitors', (await call(null, 'GET', `/api/catalog/products/${id}`)).status === 404);
  check('manager changes the price', (await call(manager.token, 'PUT', `/api/admin/catalog/products/${id}/price`, { mrp: 1600, sellingPrice: 1399 })).status === 200);
  check('publish makes it visible', (await call(manager.token, 'PATCH', `/api/admin/catalog/products/${id}/publish`)).status === 200 && (await call(null, 'GET', `/api/catalog/products/${id}`)).status === 200);
  const history = await call(manager.token, 'GET', `/api/admin/catalog/products/${id}/history`);
  const actions = (history.json ?? []).map((h) => h.action);
  check('every step is in the audit history with the manager as actor', ['CREATED', 'PRICE_CHANGED', 'STARTING_STOCK_SET', 'PUBLISHED'].every((a) => actions.includes(a)) && history.json.every((h) => h.actorId === manager.id), JSON.stringify(actions));
  check('archive removes it from the shop again', (await call(manager.token, 'PATCH', `/api/admin/catalog/products/${id}/archive`)).status === 200 && (await call(null, 'GET', `/api/catalog/products/${id}`)).status === 404);
} catch (e) {
  console.log('FAIL  script error', e.message); failed++;
} finally {
  for (const id of created) {
    for (const t of ['catalog_audit_log', 'product_variants', 'product_tags', 'prices', 'inventory', 'product_images', 'product_attributes']) sql(`DELETE FROM ${t} WHERE product_id = '${id}'`);
    sql(`DELETE FROM products WHERE id = '${id}'`);
  }
  for (const e of Object.values(emails)) {
    sql(`DELETE FROM role_audit_log WHERE target_email = '${e}'`);
    sql(`DELETE FROM customer_roles WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`);
    try { sql(`DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customer_auth_providers WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customers WHERE email = '${e}'`); } catch { /* a table that references the account: leave it, it is a throwaway test account */ }
  }
  console.log(failed ? `${failed} check(s) FAILED` : 'all checks passed');
  process.exit(failed ? 1 : 0);
}
