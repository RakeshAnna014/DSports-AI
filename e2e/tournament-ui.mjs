// Real-browser journey for tournaments on the REAL stack (real Java backend + database, real Chrome):
// an organiser creates a league in the browser, adds two of their teams from a list and a third person's team by its code, makes the fixtures, and makes a scorer invite link;
// a volunteer opens the link and becomes a scorer (a second person opening the same link is told it is no longer valid); a match is scored (through the API, with the hand-scored
// match of the plan), and an anonymous visitor then sees the points table with net run rate, the fixture result, the leaders and the awards, and opens the scorecard.
// The scoring log is append-only (a trigger refuses DELETE), so the clean-up bypasses it with session_replication_role = replica, on the local test database only (see lib/localTestGuard.mjs).
// Usage: node tournament-ui.mjs [shotDir]      (needs the frontend on :3000 and the backend on :8080)
import { chromium } from 'playwright';
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { assertLocalTestDatabase as assertLocalTestDatabaseWith, TEST_CONTAINER, TEST_DATABASE } from './lib/localTestGuard.mjs';

const shots = process.argv[2] ?? '.';
const BASE = process.env.E2E_BASE ?? 'http://localhost:3000';
const API = process.env.E2E_API ?? 'http://127.0.0.1:8080';
const PASSWORD = 'Passw0rd!x';
const run = Math.random().toString(36).slice(2, 8);
const cupName = `UI Cup ${run}`;
let failed = false;
const log = (...a) => console.log('[tournament-ui]', ...a);

const DOCKER = process.env.DOCKER_BIN || (existsSync('C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe') ? 'C:/Program Files/Rancher Desktop/resources/resources/win32/bin/docker.exe' : 'docker');
const sql = (q) => execFileSync(DOCKER, ['exec', TEST_CONTAINER, 'psql', '-U', 'dsports', '-d', TEST_DATABASE, '-tAc', q], { encoding: 'utf8' }).trim();
const emails = { organiser: `tui-org-${run}@example.com`, other: `tui-other-${run}@example.com`, volunteer: `tui-vol-${run}@example.com`, outsider: `tui-out-${run}@example.com` };

async function api(method, path, token, body) {
  const r = await fetch(`${API}${path}`, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await r.text();
  let json = null; try { json = text ? JSON.parse(text) : null; } catch { /* not JSON */ }
  return { status: r.status, body: json };
}
const must = (r, expected, what) => { if (r.status !== expected) throw new Error(`${what}: HTTP ${r.status} ${JSON.stringify(r.body)}`); return r.body; };

async function account(email) {
  const reg = await fetch(`${API}/api/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: PASSWORD, firstName: 'Tui', lastName: 'Test' }) });
  if (reg.status !== 201) throw new Error(`register ${email}: ${reg.status}`);
  const login = await api('POST', '/api/auth/login', null, { email, password: PASSWORD });
  return { token: login.body.accessToken, id: login.body.userId, email };
}
async function squad(owner, name, size) {
  const team = must(await api('POST', '/api/v1/teams', owner.token, { name }), 201, `team ${name}`);
  const ids = [];
  for (let i = 0; i < size; i++) {
    const p = must(await api('POST', '/api/v1/players', owner.token, { name: `${name} player ${i + 1}` }), 201, 'player');
    must(await api('POST', `/api/v1/teams/${team.id}/members`, owner.token, { playerId: p.id }), 201, 'member');
    ids.push(p.id);
  }
  return { id: team.id, name, players: ids };
}

// The hand-scored match of the plan: the first squad makes 22/2 in two overs, the second chases 23 and wins off the last ball.
const cmd = (type, extra = {}) => ({ type, ...extra });
const delivery = (kind, runs, runsType, boundary = false, dismissal) => ({ kind, runs, ...(runsType ? { runsType } : {}), boundary, ...(dismissal ? { dismissal } : {}) });
const ball = (kind, runs, runsType) => cmd('DELIVER', { delivery: delivery(kind, runs, runsType) });
const dot = () => ball('NORMAL', 0, 'BAT');
const goldenMatch = (first, second) => {
  const l = (n) => first.players[n - 1]; const t = (n) => second.players[n - 1];
  return [
    cmd('START_INNINGS', { striker: l(1), nonStriker: l(2), bowler: t(1) }), ball('WIDE', 0), ball('NORMAL', 1, 'BAT'), cmd('DELIVER', { delivery: delivery('NO_BALL', 4, 'BAT', true) }), ball('NORMAL', 2, 'BAT'), ball('NORMAL', 1, 'BYE'),
    cmd('DELIVER', { delivery: delivery('NORMAL', 1, 'BAT', false, { type: 'RUN_OUT', batterOut: l(1), end: 'BATTING_END', fielderId: t(3) }) }), cmd('SELECT_BATTER', { batterId: l(3) }),
    cmd('DELIVER', { delivery: delivery('NORMAL', 0, 'BAT', false, { type: 'BOWLED' }) }), cmd('SELECT_BATTER', { batterId: l(4) }), dot(), cmd('SELECT_BOWLER', { bowlerId: t(2) }),
    ball('NORMAL', 1, 'BAT'), ball('NORMAL', 2, 'BAT'), cmd('RETIRE_BATTER', { batterId: l(4), retirement: 'HURT' }), cmd('SELECT_BATTER', { batterId: l(5) }), cmd('CHANGE_BOWLER', { bowlerId: t(3) }),
    dot(), ball('NORMAL', 1, 'BAT'), cmd('DELIVER', { delivery: delivery('NORMAL', 6, 'BAT', true) }), ball('NORMAL', 1, 'BAT'),
    cmd('START_INNINGS', { striker: t(1), nonStriker: t(2), bowler: l(1) }), cmd('DELIVER', { delivery: delivery('NORMAL', 6, 'BAT', true) }), cmd('DELIVER', { delivery: delivery('NORMAL', 4, 'BAT', true) }),
    ball('NORMAL', 1, 'BAT'), ball('NORMAL', 1, 'BAT'), cmd('DELIVER', { delivery: delivery('NORMAL', 6, 'BAT', true) }), dot(), cmd('SELECT_BOWLER', { bowlerId: l(2) }),
    ball('WIDE', 0), ball('NORMAL', 1, 'BAT'), dot(), dot(), dot(), dot(), ball('NORMAL', 3, 'BAT'),
  ];
};

const browser = await chromium.launch({ channel: 'chrome', headless: true });
const sessions = [];
async function session(label) {
  const context = await browser.newContext({ viewport: { width: 1360, height: 1000 } });
  const page = await context.newPage();
  page.setDefaultNavigationTimeout(180000);
  page.setDefaultTimeout(30000);
  page.__problems = [];
  // Known and deliberate: a new account has no cart or wishlist; a dead invite link is answered with 410; a visitor who is not the organiser is refused nothing here.
  const EXPECTED = /\/api\/v1\/(cart|wishlist)$|\/api\/v1\/scorer-invites\/redeem$/;
  page.on('console', (m) => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) page.__problems.push(`${label} console: ${m.text()}`); });
  page.on('pageerror', (e) => page.__problems.push(`${label} pageerror: ${e.message}`));
  page.on('response', (r) => { if (r.status() >= 500 || (r.status() >= 400 && !EXPECTED.test(r.url()))) page.__problems.push(`${label} HTTP ${r.status()} ${r.url()}`); });
  sessions.push({ label, page });
  return page;
}
async function step(page, name, fn) {
  try { await fn(); log('OK  ', name); } catch (e) {
    failed = true; log('FAIL', name, '-', e.message.split('\n')[0]);
    try { await page.screenshot({ path: `${shots}/fail-tournament-${name.replace(/\W+/g, '_').slice(0, 60)}.png`, fullPage: true }); } catch { /* the page may be gone */ }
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

const created = { tournament: null, match: null, teams: [], players: [] };
try { assertLocalTestDatabaseWith(API, sql, null); } catch (e) { log(e.message); process.exit(2); }

try {
  const organiser = await account(emails.organiser);
  const other = await account(emails.other);
  await account(emails.volunteer);
  await account(emails.outsider);
  const lions = await squad(organiser, `Lions ${run}`, 11);
  const tigers = await squad(organiser, `Tigers ${run}`, 11);
  const panthers = await squad(other, `Panthers ${run}`, 0);
  for (const s of [lions, tigers, panthers]) { created.teams.push(s.id); created.players.push(...s.players); }

  const org = await session('organiser');
  await step(org, 'the organiser signs in and sees Tournaments in the menu', async () => {
    await login(org, emails.organiser);
    await org.getByRole('link', { name: 'Tournaments' }).first().waitFor();
    await org.getByRole('link', { name: 'Tournaments' }).first().click();
    await org.getByTestId('tournaments-page').waitFor();
  });
  await step(org, 'create a league from the form (with a friendly check first)', async () => {
    await org.getByTestId('create-tournament').click();
    await org.getByTestId('new-tournament').waitFor();
    await org.getByTestId('save-tournament').click();
    await org.getByText('Give the tournament a name.').waitFor();
    await org.getByLabel(/tournament name/i).fill(cupName);
    await org.getByLabel('City (optional)').fill(`Runcity ${run}`);
    await org.getByLabel(/overs in each match/i).fill('2');
    await org.getByTestId('save-tournament').click();
    await org.waitForURL(/\/tournaments\/[0-9a-f-]{36}$/);
    created.tournament = /tournaments\/([0-9a-f-]{36})/.exec(org.url())[1];
    await org.getByTestId('organise-panel').waitFor();            // a tournament being set up opens on the Organise tab
  });
  await step(org, 'add two of my teams from the list and a third person\'s team by its code', async () => {
    for (const team of [lions, tigers]) {
      await org.getByRole('combobox', { name: /add one of my teams/i }).click();
      await org.getByRole('option', { name: team.name, exact: true }).click();
      await org.getByTestId('add-team').click();
      await org.locator('[data-testid="team-list"]', { hasText: team.name }).waitFor();
    }
    await org.getByTestId('team-code').fill(panthers.id);
    await org.getByTestId('add-team-code').click();
    await org.locator('[data-testid="team-list"]', { hasText: panthers.name }).waitFor();
    const order = await org.getByTestId('team-list').innerText();
    if (!/1\. Lions[\s\S]*2\. Tigers[\s\S]*3\. Panthers/.test(order)) throw new Error(`the teams should be in the order they were added: ${order}`);
  });
  await step(org, 'make the fixtures after a confirmation: three matches', async () => {
    await org.getByTestId('generate-fixtures').click();
    await org.getByTestId('confirm-generate').click();
    await org.getByTestId('organise-message').waitFor();
    await org.getByTestId('tab-fixtures').click();
    await org.waitForFunction(() => document.querySelectorAll('[data-testid="fixture"]').length === 3);
    created.match = sql(`SELECT f.match_id FROM tournament_fixtures f JOIN teams a ON a.id = f.team_a_id JOIN teams b ON b.id = f.team_b_id WHERE f.tournament_id = '${created.tournament}' AND a.name || b.name IN ('Lions ${run}Tigers ${run}', 'Tigers ${run}Lions ${run}')`);
    if (!/^[0-9a-f-]{36}$/.test(created.match)) throw new Error('the Lions v Tigers match should exist');
  });

  let inviteUrl = null;
  await step(org, 'make a scorer invite link for a fixture and copy it', async () => {
    const card = org.locator('[data-testid="fixture"]', { hasText: `Lions ${run} vs Tigers ${run}` }).or(org.locator('[data-testid="fixture"]', { hasText: `Tigers ${run} vs Lions ${run}` })).first();
    await card.getByTestId('fixture-invite').click();
    await org.getByTestId('invite-create').click();
    await org.getByTestId('invite-created').waitFor();
    inviteUrl = await org.getByLabel('Scorer invite link').inputValue();
    if (!/\/scorer-invite#[A-Za-z0-9_-]{40,}$/.test(inviteUrl)) throw new Error(`the link should carry its secret after #: ${inviteUrl}`);
    await org.screenshot({ path: `${shots}/tournament-ui-invite.png`, fullPage: true });
    await org.keyboard.press('Escape');
  });

  const volunteer = await session('volunteer');
  await step(volunteer, 'a volunteer opens the link, signs in and becomes a scorer', async () => {
    await login(volunteer, emails.volunteer);
    await volunteer.goto(inviteUrl);
    await volunteer.getByTestId('invite-page').waitFor();
    await volunteer.getByTestId('invite-accept').click();
    await volunteer.getByTestId('invite-accepted').waitFor();
    const status = (await api('GET', `/api/v1/matches/${created.match}`, (await api('POST', '/api/auth/login', null, { email: emails.volunteer, password: PASSWORD })).body.accessToken)).status;
    if (status !== 200) throw new Error(`the new scorer should see the match, got ${status}`);
  });
  const outsider = await session('outsider');
  await step(outsider, 'the same link opened by someone else is no longer valid', async () => {
    await login(outsider, emails.outsider);
    await outsider.goto(inviteUrl);
    await outsider.getByTestId('invite-accept').click();
    const text = await outsider.getByTestId('invite-problem').innerText();
    if (!/no longer valid/.test(text)) throw new Error(`the message should say the link is no longer valid: ${text}`);
  });

  await step(org, 'a match is scored: Tigers chase 23 and win', async () => {
    const token = organiser.token;
    const m = created.match;
    must(await api('POST', `/api/v1/matches/${m}/toss`, token, { winnerTeamId: lions.id, decision: 'BAT' }), 200, 'toss');
    for (const s of [lions, tigers]) must(await api('PUT', `/api/v1/matches/${m}/playing-xi`, token, { teamId: s.id, playerIds: s.players }), 200, 'xi');
    const commands = goldenMatch(lions, tigers);
    for (let i = 0; i < commands.length; i++) must(await api('POST', `/api/v1/matches/${m}/scoring/commands`, token, { clientEventId: crypto.randomUUID(), expectedSeq: i, command: commands[i] }), 200, `command ${i + 1}`);
  });

  const visitor = await session('visitor');
  await step(visitor, 'an anonymous visitor sees the points table with net run rate', async () => {
    await visitor.goto(`${BASE}/tournaments/${created.tournament}`);
    await visitor.getByTestId('tournament-page').waitFor();
    await visitor.getByTestId('standing-row').first().waitFor();
    const rows = await visitor.getByTestId('standing-row').allInnerTexts();
    if (rows.length !== 3) throw new Error(`three teams expected: ${rows.length}`);
    if (!rows[0].includes(`Tigers ${run}`) || !/\b2\b/.test(rows[0]) || !/\+\d+\.\d{3}/.test(rows[0])) throw new Error(`Tigers should lead with 2 points and a positive net run rate: ${rows[0]}`);
    if (!/-\d+\.\d{3}/.test(rows.find((r) => r.includes(`Lions ${run}`)))) throw new Error('Lions should have a negative net run rate');
    if (await visitor.getByTestId('tab-organise').count()) throw new Error('a visitor must not see the Organise tab');
    await visitor.screenshot({ path: `${shots}/tournament-ui-table.png`, fullPage: true });
  });
  await step(visitor, 'fixtures show the result and open the scorecard', async () => {
    await visitor.getByTestId('tab-fixtures').click();
    await visitor.waitForFunction(() => document.querySelectorAll('[data-testid="fixture"]').length === 3);
    const summary = await visitor.getByTestId('fixture-summary').first().innerText();
    if (!/Tigers .* won by 10 wickets/.test(summary)) throw new Error(`the result should be shown: ${summary}`);
    if (await visitor.getByTestId('fixture-invite').count()) throw new Error('a visitor must not see the organiser buttons');
    await visitor.locator('[data-state="FINISHED"]').getByTestId('fixture-scorecard').click();
    await visitor.waitForURL(new RegExp(`/m/${created.match}`));
    await visitor.getByText(/Tigers .* won by/).first().waitFor();
  });
  await step(visitor, 'leaders and awards are worked out from the scored match', async () => {
    await visitor.goto(`${BASE}/tournaments/${created.tournament}`);
    await visitor.getByTestId('tab-leaders').click();
    await visitor.getByTestId('board-runs').getByTestId('board-row').first().waitFor();
    const runs = await visitor.getByTestId('board-runs').innerText();
    if (!/1\. .* player \d+/.test(runs)) throw new Error(`most runs should list a player: ${runs}`);
    await visitor.getByTestId('tab-awards').click();
    const best = await visitor.getByTestId('award-tournament').innerText();
    if (!/points: /.test(best)) throw new Error(`the award should show how its points were earned: ${best}`);
    await visitor.getByTestId('award-match').first().waitFor();
    if (!/How points are given/.test(await visitor.getByTestId('award-weights').innerText())) throw new Error('the formula should be shown');
    await visitor.screenshot({ path: `${shots}/tournament-ui-awards.png`, fullPage: true });
  });

  for (const { label, page } of sessions) {
    if (page.__problems.length) { failed = true; log('FAIL', `${label} had browser problems:\n  ${page.__problems.join('\n  ')}`); } else log('OK  ', `${label}: no console errors, no failed requests`);
  }
} catch (e) {
  failed = true; log('FAIL script error', e.message);
} finally {
  await browser.close();
  try {
    if (created.tournament || created.match) {
      assertLocalTestDatabaseWith(API, sql, created.match);
      const list = (ids) => ids.map((i) => `'${i}'`).join(',');
      const matchIds = created.tournament ? sql(`SELECT match_id FROM tournament_fixtures WHERE tournament_id = '${created.tournament}' AND match_id IS NOT NULL`).split('\n').filter(Boolean) : [];
      const owners = Object.values(emails).map((e) => sql(`SELECT id FROM customers WHERE email = '${e}'`)).filter(Boolean);
      const statements = [
        ...(matchIds.length ? [`DELETE FROM scorer_invite_audit WHERE match_id IN (${list(matchIds)})`, `DELETE FROM scorer_invites WHERE match_id IN (${list(matchIds)})`] : []),
        ...(created.tournament ? [`DELETE FROM tournament_fixtures WHERE tournament_id = '${created.tournament}'`, `DELETE FROM tournament_teams WHERE tournament_id = '${created.tournament}'`, `DELETE FROM tournaments WHERE id = '${created.tournament}'`] : []),
        ...(matchIds.length ? [`DELETE FROM player_match_stats WHERE match_id IN (${list(matchIds)})`, `DELETE FROM ball_shots WHERE match_id IN (${list(matchIds)})`, `DELETE FROM ball_events WHERE match_id IN (${list(matchIds)})`,
          `DELETE FROM match_snapshots WHERE match_id IN (${list(matchIds)})`, `DELETE FROM match_players WHERE match_id IN (${list(matchIds)})`, `DELETE FROM match_scorers WHERE match_id IN (${list(matchIds)})`,
          `DELETE FROM matches WHERE id IN (${list(matchIds)})`] : []),
        ...(created.teams.length ? [`DELETE FROM team_members WHERE team_id IN (${list(created.teams)})`, `DELETE FROM teams WHERE id IN (${list(created.teams)})`] : []),
        ...(created.players.length ? [`DELETE FROM players WHERE id IN (${list(created.players)})`] : []),
        ...owners.flatMap((o) => [`DELETE FROM notifications WHERE user_id = '${o}'`, `DELETE FROM refresh_tokens WHERE user_id = '${o}'`, `DELETE FROM customer_roles WHERE customer_id = '${o}'`,
          `DELETE FROM customer_auth_providers WHERE customer_id = '${o}'`, `DELETE FROM customer_addresses WHERE customer_id = '${o}'`, `DELETE FROM customers WHERE id = '${o}'`]),
      ];
      sql(`SET session_replication_role = replica; ${statements.join('; ')}`);
      log('cleaned up test data (the append-only guard was bypassed with session_replication_role, on the local test database only)');
    }
  } catch (e) { log('CLEANUP PROBLEM', e.message.split('\n')[0]); failed = true; }
}
log(failed ? 'FAILED' : 'ALL STEPS PASSED');
process.exit(failed ? 1 : 0);
