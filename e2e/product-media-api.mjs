// Real-stack check (real Java backend + real local database + real storage folder, no browser): product photos end to end over HTTP.
// A throwaway administrator is made by the documented one-off SQL, the catalog manager through the real admin API; everything created is removed by exact id.
// Usage: node product-media-api.mjs   (the backend must be running on :8080 with the media feature)
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { deflateSync } from 'node:zlib';

const API = 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', 'dsports-postgres', 'psql', '-U', 'dsports', '-d', 'dsports', '-tAc', q], { encoding: 'utf8' }).trim();
const emails = { admin: `pm-admin-${run}@example.com`, manager: `pm-manager-${run}@example.com`, customer: `pm-cust-${run}@example.com` };
let failed = 0;
const check = (name, ok, detail = '') => { console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  ' + detail}`); if (!ok) failed++; };

const crcTable = Array.from({ length: 256 }, (_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; });
const crc32 = (buf) => { let c = 0xffffffff; for (const b of buf) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(body));
  return Buffer.concat([len, body, crc]);
}
/** A plain RGB PNG with a diagonal gradient, made with no libraries. */
function png(width, height, claimedWidth = width, claimedHeight = height) {
  const rows = [];
  for (let y = 0; y < height; y++) {
    const row = Buffer.alloc(1 + width * 3);
    for (let x = 0; x < width; x++) { row[1 + x * 3] = (x * 255 / width) | 0; row[2 + x * 3] = (y * 255 / height) | 0; row[3 + x * 3] = 120; }
    rows.push(row);
  }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(claimedWidth, 0); ihdr.writeUInt32BE(claimedHeight, 4); ihdr[8] = 8; ihdr[9] = 2;
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(Buffer.concat(rows))), chunk('IEND', Buffer.alloc(0))]);
}

async function call(token, method, path, body) {
  const r = await fetch(API + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}
async function upload(token, productId, bytes, filename, type, extra = '') {
  const form = new FormData();
  form.append('file', new Blob([bytes], { type }), filename);
  form.append('alt', 'Front of the bat');
  const r = await fetch(`${API}/api/admin/catalog/products/${productId}/media${extra}`, { method: 'POST', headers: { Authorization: `Bearer ${token}` }, body: form });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}
async function account(email) {
  const reg = await call(null, 'POST', '/api/auth/register', { email, password: PASSWORD, firstName: 'Test', lastName: 'Media' });
  if (reg.status !== 201) throw new Error(`register ${email}: ${reg.status}`);
}
async function login(email) { const r = await call(null, 'POST', '/api/auth/login', { email, password: PASSWORD }); return { token: r.json.accessToken, id: r.json.userId }; }

const created = [];
try {
  for (const e of Object.values(emails)) await account(e);
  sql(`INSERT INTO customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers WHERE email = '${emails.admin}'`);
  const admin = await login(emails.admin);
  const customer = await login(emails.customer);
  check('administrator gives the catalog-manager role', (await call(admin.token, 'POST', '/api/v1/admin/catalog-managers', { email: emails.manager })).status === 201);
  const manager = await login(emails.manager);

  const sportId = (await call(manager.token, 'GET', '/api/admin/catalog/sports')).json?.[0]?.id;
  const brandId = (await call(manager.token, 'GET', '/api/admin/catalog/brands')).json?.[0]?.id;
  const categoryId = (await call(manager.token, 'GET', '/api/admin/catalog/categories')).json?.[0]?.id;
  const draft = await call(manager.token, 'POST', '/api/admin/catalog/products/draft', { name: `Photo check bat ${run}`, brandId, categoryId, sportId, mrp: 1500, sellingPrice: 1299, startingStock: 3 });
  const id = draft.json?.product?.id; if (id) created.push(id);
  check('manager creates a draft', draft.status === 201, draft.status);

  const ok = await upload(manager.token, id, png(1200, 800), 'bat.png', 'image/png');
  check('a PNG photo is accepted and becomes the main photo', ok.status === 201 && ok.json?.main === true, JSON.stringify(ok));
  const photoId = ok.json?.id;
  for (const [size, edge] of [['thumb', 200], ['card', 600], ['full', 1200]]) {
    const r = await fetch(`${API}/api/media/${photoId}/${size}`);
    const bytes = Buffer.from(await r.arrayBuffer());
    const isJpeg = bytes[0] === 0xff && bytes[1] === 0xd8;
    check(`${size} is served publicly as a re-encoded picture with safe headers`, r.status === 200 && isJpeg && r.headers.get('content-type') === 'image/jpeg' && r.headers.get('x-content-type-options') === 'nosniff' && /immutable/.test(r.headers.get('cache-control') || ''), `${r.status} ${r.headers.get('content-type')}`);
  }
  check('the picture is not changeable by the public (POST refused)', (await fetch(`${API}/api/media/${photoId}/full`, { method: 'POST' })).status === 401);
  check('path traversal and unknown ids are refused', (await Promise.all(['..%2f..%2fetc%2fpasswd/full', 'not-a-uuid/full', `${crypto.randomUUID()}/full`, `${photoId}/original`].map((p) => fetch(`${API}/api/media/${p}`).then((r) => r.status)))).every((s) => s === 400 || s === 404));

  check('an SVG pretending to be a JPEG is refused with a friendly message', await (async () => { const r = await upload(manager.token, id, Buffer.from('<svg xmlns="http://www.w3.org/2000/svg"><script>alert(1)</script></svg>'), 'x.jpg', 'image/jpeg'); return r.status === 400 && /JPEG or PNG/.test(JSON.stringify(r.json)); })());
  check('a tiny file that claims 60000 x 60000 pixels is refused before decoding', await (async () => { const r = await upload(manager.token, id, png(2, 2, 60000, 60000), 'bomb.png', 'image/png'); return r.status === 400 && /too large/.test(JSON.stringify(r.json)); })());
  check('a file over 5 MB is refused', await (async () => { const big = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff]), Buffer.alloc(5 * 1024 * 1024 + 2000)]); const r = await upload(manager.token, id, big, 'big.jpg', 'image/jpeg'); return r.status === 400 || r.status === 413; })());
  check('a customer cannot upload', (await upload(customer.token, id, png(50, 50), 'a.png', 'image/png')).status === 403);

  const shop = await call(manager.token, 'GET', `/api/admin/catalog/products/${id}`);
  check('the product picture list points at the new photo', shop.json?.images?.[0]?.url === `/api/media/${photoId}/full` && shop.json.images[0].primary === true, JSON.stringify(shop.json?.images));
  await call(manager.token, 'PATCH', `/api/admin/catalog/products/${id}/publish`);
  const pub = await call(null, 'GET', `/api/catalog/products/${id}`);
  check('after publishing, the public product shows the photo', pub.status === 200 && pub.json?.images?.[0]?.url === `/api/media/${photoId}/full`, JSON.stringify(pub.json));

  const history = await call(manager.token, 'GET', `/api/admin/catalog/products/${id}/history`);
  check('the photo is in the audit history with the manager as actor', history.json?.some((h) => h.action === 'IMAGE_ADDED' && h.actorId === manager.id));
  check('the photo can be removed and its files are gone', (await call(manager.token, 'DELETE', `/api/admin/catalog/products/${id}/media/${photoId}`)).status === 204 && (await fetch(`${API}/api/media/${photoId}/full`)).status === 404);
} catch (e) {
  console.log('FAIL  script error', e.message); failed++;
} finally {
  for (const id of created) {
    for (const t of ['catalog_audit_log', 'product_variants', 'product_tags', 'prices', 'inventory', 'product_images', 'product_attributes', 'product_media']) sql(`DELETE FROM ${t} WHERE product_id = '${id}'`);
    sql(`DELETE FROM products WHERE id = '${id}'`);
  }
  for (const e of Object.values(emails)) {
    sql(`DELETE FROM role_audit_log WHERE target_email = '${e}'`);
    sql(`DELETE FROM customer_roles WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`);
    try { sql(`DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customer_auth_providers WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customers WHERE email = '${e}'`); } catch { /* a throwaway test account that is still referenced: leave it */ }
  }
  console.log(failed ? `${failed} check(s) FAILED` : 'all checks passed');
  process.exit(failed ? 1 : 0);
}
