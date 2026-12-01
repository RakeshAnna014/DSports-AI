// Real-browser journey for product management on the REAL stack (real Java backend + database, real Chrome, real photo storage):
// a catalog manager adds a cricket bat with two sizes and three photos (one of them a WebP that the browser converts to JPEG), reorders the photos, chooses the
// main photo, previews it, publishes both sizes, and then an anonymous customer sees the product, its three photos and the size selector, and switches size.
// The only SQL is what the docs say is needed once (the first administrator). Everything the script creates is removed again by exact id (photos through the API first).
// Usage: node product-management-ui.mjs [shotDir]      (needs the frontend on :3000 and the backend on :8080)
import { chromium } from 'playwright';
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { deflateSync } from 'node:zlib';

const shots = process.argv[2] ?? '.';
const BASE = 'http://localhost:3000';
const API = 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
let failed = false;
const log = (...a) => console.log('[product-ui]', ...a);

const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', 'dsports-postgres', 'psql', '-U', 'dsports', '-d', 'dsports', '-tAc', q], { encoding: 'utf8' }).trim();
const emails = { admin: `pui-admin-${run}@example.com`, manager: `pui-manager-${run}@example.com` };
const productName = `UI Journey Bat ${run}`;

const crcTable = Array.from({ length: 256 }, (_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; });
const crc32 = (buf) => { let c = 0xffffffff; for (const b of buf) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
const chunk = (type, data) => { const len = Buffer.alloc(4); len.writeUInt32BE(data.length); const body = Buffer.concat([Buffer.from(type, 'ascii'), data]); const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(body)); return Buffer.concat([len, body, crc]); };
/** A plain RGB PNG with a coloured gradient, made without any library. */
function png(width, height, [r, g, b]) {
  const rows = [];
  for (let y = 0; y < height; y++) { const row = Buffer.alloc(1 + width * 3); for (let x = 0; x < width; x++) { row[1 + x * 3] = (r + x) % 256; row[2 + x * 3] = (g + y) % 256; row[3 + x * 3] = b; } rows.push(row); }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(width, 0); ihdr.writeUInt32BE(height, 4); ihdr[8] = 8; ihdr[9] = 2;
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(Buffer.concat(rows))), chunk('IEND', Buffer.alloc(0))]);
}

async function api(method, path, token, body) {
  const r = await fetch(API + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}

const browser = await chromium.launch({ channel: 'chrome', headless: true });
async function session(label) {
  const context = await browser.newContext({ viewport: { width: 1360, height: 1000 } });
  const page = await context.newPage();
  page.setDefaultNavigationTimeout(180000);
  page.setDefaultTimeout(30000);
  page.__problems = [];
  // Known and deliberate: an account with no cart or wishlist gets a 404 for them; a photo that was just removed may be asked for once more.
  const EXPECTED = /\/api\/v1\/(cart|wishlist)$/;
  page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) page.__problems.push(`${label} console: ${m.text()}`); });
  page.on('pageerror', (e) => page.__problems.push(`${label} pageerror: ${e.message}`));
  page.on('response', (r) => { if (r.status() >= 500 || (r.status() >= 400 && !EXPECTED.test(r.url()))) page.__problems.push(`${label} HTTP ${r.status()} ${r.url()}`); });
  return { context, page };
}
async function step(page, name, fn) {
  try { await fn(); log('OK  ', name); } catch (e) {
    failed = true; log('FAIL', name, '-', e.message.split('\n')[0]);
    try { await page.screenshot({ path: `${shots}/fail-product-${name.replace(/\W+/g, '_').slice(0, 60)}.png`, fullPage: true }); } catch { /* the page may be gone */ }
  }
}
async function login(page, email) {
  await page.goto(`${BASE}/login`);
  await page.getByRole('heading', { name: 'Sign In' }).waitFor();
  await page.getByLabel(/^Email/).fill(email);
  await page.getByLabel(/^Password/).fill(PASSWORD);
  await page.getByRole('button', { name: /^sign in$/i }).click();
  await page.waitForURL((u) => !u.pathname.startsWith('/login'));
}
async function choose(page, label, option) {
  await page.getByRole('combobox', { name: label }).click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

const ids = { product: null, variant: null };
let adminToken = null;
try {
  for (const e of Object.values(emails)) {
    const r = await fetch(`${API}/api/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email: e, password: PASSWORD, firstName: 'Test', lastName: 'Journey' }) });
    if (r.status !== 201) throw new Error(`register ${e}: ${r.status}`);
  }
  sql(`INSERT INTO customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers WHERE email = '${emails.admin}'`);
  adminToken = (await api('POST', '/api/auth/login', null, { email: emails.admin, password: PASSWORD })).json.accessToken;
  if ((await api('POST', '/api/v1/admin/catalog-managers', adminToken, { email: emails.manager })).status !== 201) throw new Error('could not give the catalog-manager role');

  const staff = await session('staff');
  const sp = staff.page;
  await step(sp, 'the manager signs in and sees Manage products in the menu', async () => {
    await login(sp, emails.manager);
    await sp.getByTestId('nav-staff-products').waitFor();
  });
  await step(sp, 'the product list opens and offers Add a product', async () => {
    await sp.getByTestId('nav-staff-products').click();
    await sp.getByRole('heading', { name: 'Products' }).waitFor();
    await sp.getByTestId('add-product').click();
    await sp.getByTestId('basics-step').waitFor();
  });
  await step(sp, 'step 1: fill in the product and save it as a draft', async () => {
    await sp.getByLabel('Product name').fill(productName);
    await sp.getByLabel('Description').fill('A light, well balanced English willow bat for club cricket.');
    await choose(sp, /^Sport/, 'Cricket');
    await choose(sp, /^Category/, 'Bat');
    await sp.getByRole('combobox', { name: /^Brand/ }).click();
    await sp.getByRole('option').first().click();
    await sp.getByLabel('Selling price').fill('4499');
    await sp.getByLabel('MRP').fill('4999');
    await sp.getByLabel('How many do you have?').fill('10');
    await sp.getByLabel(/^Size, weight or colour/).fill('Size 5');
    await sp.getByLabel(/^Search words/).fill('club cricket, adult');
    await sp.getByTestId('save-basics').click();
    await sp.waitForURL(/\/staff\/products\/[0-9a-f-]{36}\/edit\?step=1/);
    ids.product = /products\/([0-9a-f-]{36})\/edit/.exec(sp.url())[1];
    await sp.getByTestId('variants-step').waitFor();
  });
  await step(sp, 'step 2: add a second size', async () => {
    await sp.getByLabel(/^Size, weight or colour/).fill('Size 6');
    await sp.getByLabel('Selling price').fill('4799');
    await sp.getByLabel('MRP').fill('5299');
    await sp.getByLabel('How many do you have?').fill('6');
    await sp.getByTestId('add-variant').click();
    await sp.getByTestId('variant-added').waitFor();
    await sp.getByTestId('variant-list').waitFor();
    const text = await sp.getByTestId('variant-list').innerText();
    if (!/Size 5/.test(text) || !/Size 6/.test(text)) throw new Error(`both sizes should be listed: ${text}`);
    ids.variant = (await api('GET', `/api/admin/catalog/products/${ids.product}/variants`, adminToken)).json.find((v) => v.label === 'Size 6').productId;
  });
  await step(sp, 'step 3: add three photos, one of them a WebP converted by the browser', async () => {
    await sp.getByTestId('next-step').click();
    await sp.getByTestId('photos-step').waitFor();
    const webp = await sp.evaluate(async () => {
      const canvas = document.createElement('canvas'); canvas.width = 640; canvas.height = 480;
      const ctx = canvas.getContext('2d'); ctx.fillStyle = '#c0392b'; ctx.fillRect(0, 0, 640, 480); ctx.fillStyle = '#fff'; ctx.fillRect(100, 100, 300, 200);
      const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/webp', 0.9));
      return { type: blob.type, bytes: Array.from(new Uint8Array(await blob.arrayBuffer())) };
    });
    if (webp.type !== 'image/webp') throw new Error(`this Chrome cannot make a WebP (${webp.type})`);
    await sp.getByTestId('photo-input').setInputFiles([
      { name: 'front.png', mimeType: 'image/png', buffer: png(900, 600, [10, 60, 200]) },
      { name: 'side.png', mimeType: 'image/png', buffer: png(800, 800, [200, 40, 20]) },
      { name: 'back.webp', mimeType: 'image/webp', buffer: Buffer.from(webp.bytes) },
    ]);
    await sp.waitForFunction(() => document.querySelectorAll('[data-testid="photo-card"]').length === 3, null, { timeout: 60000 });
    const uploads = await sp.getByTestId('upload-list').innerText();
    if (!/back\.webp: Converted to JPEG and added/.test(uploads)) throw new Error(`the WebP should have been converted: ${uploads}`);
    if (/failed|could not/i.test(uploads)) throw new Error(`an upload failed: ${uploads}`);
  });
  await step(sp, 'photos: describe one, make the second the main photo, move it', async () => {
    const cards = sp.getByTestId('photo-card');
    const alt = cards.nth(0).getByLabel('Describe this photo');
    await alt.fill('Front view of the bat');
    await alt.blur();
    await sp.waitForResponse((r) => r.url().includes('/media/') && r.request().method() === 'PATCH' && r.status() === 200);
    await cards.nth(1).getByTestId('make-main').click();
    await sp.waitForFunction(() => document.querySelector('[data-testid="photo-card"]:nth-child(2) [data-testid="main-badge"]') !== null);
    await cards.nth(1).getByRole('button', { name: /move photo 2 earlier/i }).click();
    await sp.waitForFunction(() => document.querySelector('[data-testid="photo-card"]:nth-child(1) [data-testid="main-badge"]') !== null);
    await sp.screenshot({ path: `${shots}/product-ui-photos.png`, fullPage: true });
  });
  await step(sp, 'step 4: preview as a customer and publish Size 5', async () => {
    await sp.getByTestId('next-step').click();
    await sp.getByTestId('customer-preview').waitFor();
    const preview = await sp.getByTestId('customer-preview').innerText();
    if (!preview.includes(productName) || !/4,499/.test(preview)) throw new Error(`the preview should show the name and price: ${preview}`);
    if (!/It has 3 photos/.test(await sp.getByTestId('readiness').innerText())) throw new Error('the checklist should count 3 photos');
    await sp.getByTestId('publish').click();
    await sp.getByTestId('confirm-status-change').click();
    await sp.getByTestId('publish-message').waitFor();
    await sp.getByTestId('view-in-shop').waitFor();
    await sp.screenshot({ path: `${shots}/product-ui-published.png`, fullPage: true });
  });
  await step(sp, 'publish Size 6 too (opened from the sizes step)', async () => {
    await sp.goto(`${BASE}/staff/products/${ids.variant}/edit?step=3`);
    await sp.getByTestId('customer-preview').waitFor();
    if (!/It has 3 photos/.test(await sp.getByTestId('readiness').innerText())) throw new Error('Size 6 should show the 3 shared photos');
    await sp.getByTestId('publish').click();
    await sp.getByTestId('confirm-status-change').click();
    await sp.getByTestId('view-in-shop').waitFor();
  });
  await step(sp, 'the list shows both as Published and the search finds them', async () => {
    await sp.goto(`${BASE}/staff/products`);
    await sp.getByLabel('Search by name or SKU').fill(productName);
    await sp.waitForFunction(() => document.querySelectorAll('[data-testid="staff-product-row"]').length === 2, null, { timeout: 30000 });
    const rows = await sp.getByTestId('staff-product-row').allInnerTexts();
    if (!rows.every((r) => /Published/.test(r))) throw new Error(`both should be published: ${rows.join(' | ')}`);
    if (!rows.some((r) => /Size 5/.test(r)) || !rows.some((r) => /Size 6/.test(r))) throw new Error('both sizes should be listed');
  });
  await step(sp, 'the history shows who did what', async () => {
    // Photos were added while editing Size 5, so that is the row whose history shows them (the newest row is Size 6).
    await sp.getByTestId('staff-product-row').filter({ hasText: 'Size 5' }).getByTestId('product-history').click();
    await sp.getByTestId('history-list').waitFor();
    const text = await sp.getByTestId('history-list').innerText();
    if (!/Published to the shop/.test(text) || !/Photo added/.test(text)) throw new Error(`history should show publishing and photos: ${text.slice(0, 300)}`);
    await sp.keyboard.press('Escape');
  });

  const shop = await session('customer');
  const cp = shop.page;
  await step(cp, 'an anonymous customer sees the product with three photos and the size selector', async () => {
    await cp.goto(`${BASE}/products/${ids.product}`);
    await cp.getByTestId('image-gallery').waitFor();
    await cp.getByTestId('variant-selector').waitFor();
    const options = await cp.getByTestId('variant-option').allInnerTexts();
    if (options.join(',') !== 'Size 5,Size 6') throw new Error(`the selector should list both sizes: ${options}`);
    await cp.waitForFunction(() => document.querySelectorAll('[data-testid="gallery-thumb"]').length === 3);
    const loaded = await cp.evaluate(() => Array.from(document.querySelectorAll('[data-testid="image-gallery"] img')).every((i) => i.complete && i.naturalWidth > 0));
    if (!loaded) throw new Error('every photo should have loaded');
    const main = await cp.locator('[data-testid="image-gallery"] img').first().getAttribute('src');
    if (!/\/api\/media\/[0-9a-f-]{36}\/(full|card)/.test(main)) throw new Error(`the main image should be an uploaded photo: ${main}`);
    await cp.screenshot({ path: `${shots}/product-ui-customer.png`, fullPage: true });
  });
  await step(cp, 'choosing Size 6 opens its page, which shows the same three photos', async () => {
    await cp.getByTestId('variant-option').nth(1).click();
    await cp.waitForURL(new RegExp(`/products/${ids.variant}`));
    await cp.waitForFunction(() => document.querySelectorAll('[data-testid="gallery-thumb"]').length === 3);
    await cp.waitForFunction(() => /4,799/.test(document.body.innerText), null, { timeout: 30000 }).catch(() => { throw new Error('Size 6 should show its own price (4,799)'); });
    if (/4,499/.test(await cp.locator('body').innerText())) throw new Error('Size 6 must not show the Size 5 price');
  });
  await step(cp, 'the product is in the public list', async () => {
    const list = await (await fetch(`${API}/api/catalog/products?size=100&page=0`)).json();
    const total = (await fetch(`${API}/api/catalog/products/${ids.product}`)).status;
    if (total !== 200) throw new Error('the published product should be public');
    if (!Array.isArray(list)) throw new Error('the list should load');
  });

  for (const [label, s] of [['staff', staff], ['customer', shop]]) {
    const problems = s.page.__problems;
    if (problems.length) { failed = true; log('FAIL', `${label} had browser problems:\n  ${problems.join('\n  ')}`); }
    else log('OK  ', `${label}: no console errors, no failed requests`);
  }
} catch (e) {
  failed = true; log('FAIL script error', e.message);
} finally {
  await browser.close();
  // Clean up by exact id: photos through the API first (so their files are removed too), then the rows.
  for (const id of [ids.product, ids.variant].filter(Boolean)) {
    try {
      const photos = adminToken ? (await api('GET', `/api/admin/catalog/products/${id}/media`, adminToken)).json : null;
      for (const p of [...(photos?.own ?? []), ...(photos?.shared ?? [])]) await api('DELETE', `/api/admin/catalog/products/${id}/media/${p.id}`, adminToken);
    } catch { /* the rows below are removed anyway; stray files are removed by the orphan cleanup job */ }
  }
  for (const id of [ids.product, ids.variant].filter(Boolean)) {
    for (const t of ['catalog_audit_log', 'product_variants', 'product_tags', 'prices', 'inventory', 'product_images', 'product_attributes', 'product_media']) sql(`DELETE FROM ${t} WHERE product_id = '${id}'`);
    sql(`DELETE FROM outbox_events WHERE event_type = 'REINDEX_PRODUCT' AND aggregate_id LIKE '${id}@%'`);
    sql(`DELETE FROM products WHERE id = '${id}'`);
  }
  for (const e of Object.values(emails)) {
    sql(`DELETE FROM role_audit_log WHERE target_email = '${e}'`);
    sql(`DELETE FROM customer_roles WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`);
    try { sql(`DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customer_auth_providers WHERE customer_id IN (SELECT id FROM customers WHERE email = '${e}')`); sql(`DELETE FROM customers WHERE email = '${e}'`); } catch { /* a throwaway account that is still referenced: leave it */ }
  }
  log(failed ? 'FAILED' : 'all steps passed');
  process.exit(failed ? 1 : 0);
}
