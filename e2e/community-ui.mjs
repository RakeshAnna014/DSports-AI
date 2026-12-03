// Real-browser journey for the community on the REAL stack (real Java backend + database, real Chrome):
// a poster asks for an opponent (a note with a phone number is refused with the server's sentence); a guest reads the post but is asked to sign in to respond;
// a second person responds once with a short note and the poster (and only the poster) sees it under My posts; three different people report the post and it disappears for everyone;
// an admin sees it in the reported list, restores it, and the poster closes it.
// Usage: node community-ui.mjs [shotDir]      (needs the frontend on :3000 and the backend on :8080)
import { chromium } from 'playwright';
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { assertLocalTestDatabase as assertLocalTestDatabaseWith, TEST_CONTAINER, TEST_DATABASE } from './lib/localTestGuard.mjs';

const shots = process.argv[2] ?? '.';
const BASE = process.env.E2E_BASE ?? 'http://localhost:3000';
const API = process.env.E2E_API ?? 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
const city = `Runcity${run.replace(/[0-9]/g, 'q')}`;
let failed = false;
const log = (...a) => console.log('[community-ui]', ...a);

const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', TEST_CONTAINER, 'psql', '-U', 'dsports', '-d', TEST_DATABASE, '-tAc', q], { encoding: 'utf8' }).trim();
const names = ['poster', 'responder', 'rep1', 'rep2', 'rep3', 'admin'];
const emails = Object.fromEntries(names.map((n) => [n, `cui-${n}-${run}@example.com`]));

async function api(method, path, token, body) {
  const r = await fetch(`${API}${path}`, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null; try { json = text ? JSON.parse(text) : null; } catch { /* not JSON */ }
  return { status: r.status, body: json };
}
async function account(email) {
  const reg = await fetch(`${API}/api/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: PASSWORD, firstName: 'Cui', lastName: 'Test' }) });
  if (reg.status !== 201) throw new Error(`register ${email}: ${reg.status}`);
}

const browser = await chromium.launch({ channel: 'chrome', headless: true });
const sessions = [];
async function session(label) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 1000 } });
  const page = await context.newPage();
  page.setDefaultNavigationTimeout(180000);
  page.setDefaultTimeout(30000);
  page.__problems = [];
  // Known and deliberate: a new account has no cart or wishlist; the phone-number note is refused with 400; a guest has no feed.
  const EXPECTED = /\/api\/v1\/(cart|wishlist)$|\/api\/v1\/community\/posts$/;
  page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) page.__problems.push(`${label} console: ${m.text()}`); });
  page.on('pageerror', (e) => page.__problems.push(`${label} pageerror: ${e.message}`));
  page.on('response', (r) => { if (r.status() >= 500 || (r.status() >= 400 && !EXPECTED.test(r.url()))) page.__problems.push(`${label} HTTP ${r.status()} ${r.url()}`); });
  sessions.push({ label, page });
  return page;
}
async function step(page, name, fn) {
  try { await fn(); log('OK  ', name); } catch (e) {
    failed = true; log('FAIL', name, '-', e.message.split('\n')[0]);
    try { await page.screenshot({ path: `${shots}/fail-community-${name.replace(/\W+/g, '_').slice(0, 60)}.png`, fullPage: true }); } catch { /* the page may be gone */ }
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
const openLooking = async (page) => {
  await page.goto(`${BASE}/community`);
  await page.getByTestId('community-page').waitFor();
  await page.getByTestId('filter-city').fill(city);
};

try { assertLocalTestDatabaseWith(API, sql, null); } catch (e) { log(e.message); process.exit(2); }

try {
  for (const n of names) await account(emails[n]);
  const adminId = sql(`SELECT id FROM customers WHERE email = '${emails.admin}'`);
  sql(`INSERT INTO customer_roles (customer_id, role) VALUES ('${adminId}', 'ADMIN')`);

  const poster = await session('poster');
  await step(poster, 'the poster sees Community in the menu and posts for an opponent', async () => {
    await login(poster, emails.poster);
    await poster.getByRole('link', { name: 'Community' }).first().click();
    await poster.getByTestId('community-page').waitFor();
    await poster.getByTestId('post-new').click();
    await poster.getByTestId('post-city').fill(city);
    await poster.getByTestId('post-date').fill(new Date(Date.now() + 3 * 86400000).toISOString().slice(0, 10));
    await poster.getByTestId('post-name').fill('Asha Rao');
    await poster.getByTestId('post-note').fill('Call me on 98765 43210');
    await poster.getByTestId('post-submit').click();
    await poster.getByTestId('post-error').waitFor();
    const text = await poster.getByTestId('post-error').innerText();
    if (!/phone numbers/.test(text)) throw new Error(`unexpected refusal: ${text}`);
    await poster.getByTestId('post-note').fill('Friendly 10 over game, bring your own kit');
    await poster.getByTestId('post-submit').click();
    await poster.getByTestId('post-new').waitFor();
  });

  const guest = await session('guest');
  await step(guest, 'a guest reads the post but is asked to sign in to respond', async () => {
    await openLooking(guest);
    await guest.getByText(/Friendly 10 over game/).waitFor();
    await guest.getByRole('link', { name: /sign in to respond/i }).waitFor();
    if (await guest.getByTestId('post-form').count()) throw new Error('a guest was shown the post form');
    await guest.screenshot({ path: `${shots}/community-guest.png`, fullPage: true });
  });

  const responder = await session('responder');
  await step(responder, 'another person responds once with a short note', async () => {
    await login(responder, emails.responder);
    await openLooking(responder);
    await responder.getByTestId('respond-open').click();
    await responder.getByTestId('respond-name').fill('Ben Roy');
    await responder.getByTestId('respond-note').fill('We can play, free after 4pm');
    await responder.getByTestId('respond-send').click();
    await responder.getByText('You responded').waitFor();
  });

  await step(poster, 'the poster, and only the poster, sees the response', async () => {
    await poster.reload();
    await poster.getByTestId('tab-mine').click();
    await poster.getByTestId('response').filter({ hasText: 'Ben Roy: We can play, free after 4pm' }).waitFor();
    await poster.screenshot({ path: `${shots}/community-my-posts.png`, fullPage: true });
    await openLooking(guest);
    await guest.getByText(/Friendly 10 over game/).waitFor();
    if (/We can play|Ben Roy/.test(await guest.locator('body').innerText())) throw new Error('the response was visible to a guest');
  });

  await step(responder, 'three different people report it and it disappears for everyone', async () => {
    for (const who of ['rep1', 'rep2', 'rep3']) {
      const s = await session(who);
      await login(s, emails[who]);
      await openLooking(s);
      await s.getByTestId('report-open').click();
      await s.getByTestId('report-send').click();
      await s.getByTestId('report-send').waitFor({ state: 'detached' });
    }
    await openLooking(guest);
    await guest.getByText(/No open posts/).waitFor();
  });

  const admin = await session('admin');
  await step(admin, 'an admin sees it in the reported list and restores it', async () => {
    await login(admin, emails.admin);
    await admin.goto(`${BASE}/admin/community`);
    await admin.getByTestId('admin-community-page').waitFor();
    const card = admin.getByTestId('reported-post').filter({ hasText: city });
    await card.waitFor();
    await card.getByText(/3 reports/).waitFor();
    await card.getByTestId('unhide').click();
    await card.getByTestId('hide').waitFor();
    await admin.screenshot({ path: `${shots}/community-admin.png`, fullPage: true });
    await openLooking(guest);
    await guest.getByText(/Friendly 10 over game/).waitFor();
  });

  await step(poster, 'the poster closes the post and it is gone', async () => {
    await poster.reload();
    await poster.getByTestId('tab-mine').click();
    await poster.getByTestId('close-post').click();
    await poster.getByText('Closed', { exact: true }).waitFor();
    await openLooking(guest);
    await guest.getByText(/No open posts/).waitFor();
  });

  for (const { label, page } of sessions) {
    if (page.__problems.length) { failed = true; log('FAIL', `${label} had browser problems:\n  ${page.__problems.join('\n  ')}`); } else log('OK  ', `${label}: no console errors, no failed requests`);
  }
} catch (e) {
  failed = true; log('FAIL script error', e.message);
} finally {
  await browser.close();
  try {
    assertLocalTestDatabaseWith(API, sql, null);
    const owners = Object.values(emails).map((e) => sql(`SELECT id FROM customers WHERE email = '${e}'`)).filter(Boolean);
    if (owners.length) {
      const list = owners.map((i) => `'${i}'`).join(',');
      const statements = [
        `DELETE FROM community_reports WHERE post_id IN (SELECT id FROM community_posts WHERE author_id IN (${list}))`,
        `DELETE FROM community_responses WHERE post_id IN (SELECT id FROM community_posts WHERE author_id IN (${list}))`,
        `DELETE FROM community_posts WHERE author_id IN (${list})`,
        `DELETE FROM follows WHERE follower_id IN (${list})`,
        ...owners.flatMap((o) => [`DELETE FROM notifications WHERE user_id = '${o}'`, `DELETE FROM refresh_tokens WHERE user_id = '${o}'`, `DELETE FROM customer_roles WHERE customer_id = '${o}'`,
          `DELETE FROM customer_auth_providers WHERE customer_id = '${o}'`, `DELETE FROM customer_addresses WHERE customer_id = '${o}'`, `DELETE FROM customers WHERE id = '${o}'`]),
      ];
      sql(statements.join('; '));
      log('cleaned up test data');
    }
  } catch (e) { log('CLEANUP PROBLEM', e.message.split('\n')[0]); failed = true; }
}
log(failed ? 'FAILED' : 'ALL STEPS PASSED');
process.exit(failed ? 1 : 0);
