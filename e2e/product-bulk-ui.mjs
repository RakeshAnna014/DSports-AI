// Real-browser journey for the CSV bulk add on the REAL stack (real Java backend + database, real Chrome):
// a catalog manager downloads the template, uploads a file with one bad row (the report names the row and the problem, nothing is created),
// uploads the corrected file, checks it, adds the drafts, and finds them in the product list as drafts that customers cannot see.
// The only SQL is what the docs say is needed once (the first administrator). Everything the script creates is removed again by exact id.
// Usage: node product-bulk-ui.mjs [shotDir]      (needs the frontend on :3000 and the backend on :8080)
import { chromium } from 'playwright';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, writeFileSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const shots = process.argv[2] ?? '.';
const BASE = 'http://localhost:3000';
const API = 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
let failed = false;
const log = (...a) => console.log('[bulk-ui]', ...a);
const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', 'dsports-postgres', 'psql', '-U', 'dsports', '-d', 'dsports', '-tAc', q], { encoding: 'utf8' }).trim();
const emails = { admin: `bui-admin-${run}@example.com`, manager: `bui-manager-${run}@example.com` };
const dir = mkdtempSync(join(tmpdir(), 'bulk-ui-'));

async function api(method, path, token, body) {
  const r = await fetch(API + path, { method, headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined });
  let json = null; try { json = await r.json(); } catch { /* no body */ }
  return { status: r.status, json };
}

const browser = await chromium.launch({ channel: 'chrome', headless: true });
const context = await browser.newContext({ viewport: { width: 1360, height: 1000 }, acceptDownloads: true });
const page = await context.newPage();
page.setDefaultNavigationTimeout(180000);
page.setDefaultTimeout(30000);
const problems = [];
page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) problems.push(`console: ${m.text()}`); });
page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
page.on('response', (r) => { if (r.status() >= 500 || (r.status() >= 400 && !/\/api\/v1\/(cart|wishlist)$/.test(r.url()))) problems.push(`HTTP ${r.status()} ${r.url()}`); });
async function step(name, fn) {
  try { await fn(); log('OK  ', name); } catch (e) {
    failed = true; log('FAIL', name, '-', e.message.split('\n')[0]);
    try { await page.screenshot({ path: `${shots}/fail-bulk-${name.replace(/\W+/g, '_').slice(0, 60)}.png`, fullPage: true }); } catch { /* the page may be gone */ }
  }
}

try {
  for (const e of Object.values(emails)) {
    const r = await fetch(`${API}/api/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email: e, password: PASSWORD, firstName: 'Test', lastName: 'Bulk' }) });
    if (r.status !== 201) throw new Error(`register ${e}: ${r.status}`);
  }
  sql(`INSERT INTO customer_roles (customer_id, role) SELECT id, 'ADMIN' FROM customers WHERE email = '${emails.admin}'`);
  const adminToken = (await api('POST', '/api/auth/login', null, { email: emails.admin, password: PASSWORD })).json.accessToken;
  if ((await api('POST', '/api/v1/admin/catalog-managers', adminToken, { email: emails.manager })).status !== 201) throw new Error('could not give the catalog-manager role');
  const brand = (await api('GET', '/api/admin/catalog/brands', adminToken)).json[0].name;

  const header = 'name,description,sport,category,brand,selling_price,mrp,starting_stock,variant_label,sku,search_words';
  const good = (n) => `"Bulk UI Item ${n} ${run}","Solid, reliable",Cricket,Bat,${brand},${900 + n},${1200 + n},${n * 3},,BULKUI-${run}-${n},bulk; ui`;
  const badFile = join(dir, 'with-problem.csv');
  const goodFile = join(dir, 'fixed.csv');
  writeFileSync(badFile, `\uFEFF${header}\r\n${good(1)}\r\n"Bulk UI Item 2 ${run}",,Cricket,Bat,NoSuchBrand,abc,10,5,,,\r\n`);
  writeFileSync(goodFile, `\uFEFF${header}\r\n${good(1)}\r\n${good(2)}\r\n${good(3)}\r\n`);

  await step('the manager signs in and opens the product list', async () => {
    await page.goto(`${BASE}/login`);
    await page.getByRole('heading', { name: 'Sign In' }).waitFor();
    await page.getByLabel(/^Email/).fill(emails.manager);
    await page.getByLabel(/^Password/).fill(PASSWORD);
    await page.getByRole('button', { name: /^sign in$/i }).click();
    await page.waitForURL((u) => !u.pathname.startsWith('/login'));
    await page.getByTestId('nav-staff-products').click();
    await page.getByTestId('bulk-add').click();
    await page.getByTestId('bulk-page').waitFor();
  });
  await step('the template downloads as a CSV with every column', async () => {
    const [download] = await Promise.all([page.waitForEvent('download'), page.getByTestId('bulk-template').click()]);
    if (download.suggestedFilename() !== 'dsports-products-template.csv') throw new Error(`unexpected file name ${download.suggestedFilename()}`);
    const text = readFileSync(await download.path(), 'utf8').replace(/^\uFEFF/, '');
    if (!text.startsWith(header)) throw new Error(`the template should start with the column names: ${text.slice(0, 120)}`);
  });
  await step('a file with a problem is reported row by row and nothing can be added', async () => {
    await page.getByTestId('bulk-input').setInputFiles(badFile);
    await page.getByTestId('bulk-check').click();
    await page.getByTestId('bulk-summary').waitFor();
    const rows = await page.getByTestId('bulk-row').allInnerTexts();
    if (rows.length !== 2) throw new Error(`two rows should be reported: ${rows.length}`);
    if (!/NoSuchBrand/.test(rows[1]) || !/is not a price/.test(rows[1])) throw new Error(`row 3 should say what is wrong: ${rows[1]}`);
    if (!/Looks good/.test(rows[0])) throw new Error(`row 2 should look good: ${rows[0]}`);
    if (await page.getByTestId('bulk-commit').count()) throw new Error('nothing should be addable while a row has a problem');
    await page.screenshot({ path: `${shots}/bulk-ui-problems.png`, fullPage: true });
  });
  await step('nothing was created by the bad file', async () => {
    const n = sql(`SELECT count(*) FROM products WHERE name LIKE 'Bulk UI Item % ${run}'`);
    if (n !== '0') throw new Error(`expected no products, found ${n}`);
  });
  await step('the corrected file checks clean and adds three drafts', async () => {
    await page.getByTestId('bulk-input').setInputFiles(goodFile);
    await page.getByTestId('bulk-check').click();
    await page.getByTestId('bulk-commit').waitFor();
    if (!/All 3 rows look good/.test(await page.getByTestId('bulk-summary').innerText())) throw new Error('the summary should say all 3 rows look good');
    await page.getByTestId('bulk-commit').click();
    await page.getByTestId('bulk-done').waitFor();
    if (!/3 drafts added/.test(await page.getByTestId('bulk-done').innerText())) throw new Error('the page should say 3 drafts were added');
    await page.screenshot({ path: `${shots}/bulk-ui-done.png`, fullPage: true });
  });
  await step('the drafts are in the list, are drafts, and customers cannot see them', async () => {
    await page.getByRole('link', { name: /see the drafts/i }).click();
    await page.getByLabel('Search by name or SKU').fill(`Bulk UI Item`);
    await page.waitForFunction(() => document.querySelectorAll('[data-testid="staff-product-row"]').length >= 3, null, { timeout: 30000 });
    const rows = (await page.getByTestId('staff-product-row').allInnerTexts()).filter((r) => r.includes(run));
    if (rows.length !== 3 || !rows.every((r) => /Draft/.test(r))) throw new Error(`three drafts expected: ${rows.join(' | ')}`);
    const ids = sql(`SELECT id FROM products WHERE name LIKE 'Bulk UI Item % ${run}'`).split('\n');
    for (const id of ids) if ((await fetch(`${API}/api/catalog/products/${id}`)).status !== 404) throw new Error('a draft must be invisible to customers');
  });
  await step('no console errors and no failed requests', async () => { if (problems.length) throw new Error(problems.join(' | ')); });
} catch (e) {
  failed = true; log('FAIL script error', e.message);
} finally {
  await browser.close();
  for (const id of sql(`SELECT id FROM products WHERE name LIKE 'Bulk UI Item % ${run}'`).split('\n').filter(Boolean)) {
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
