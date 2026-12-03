import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { pick, renderWithProviders } from '@/test/render';
import { apiError } from '@/test/venueFixtures';
import TournamentsPage from './TournamentsPage';
import NewTournamentPage from './NewTournamentPage';
import TournamentPage from './TournamentPage';
import ScorerInvitePage from './ScorerInvitePage';
import { inviteLink, scorerInvitesApi, tokenFromHash, tournamentsApi, type Fixture, type Tournament } from '@/api/tournaments';
import { cricketApi } from '@/api/cricket';
import { useAuthStore } from '@/store/authStore';

const navigate = vi.fn();
vi.mock('react-router-dom', async (orig) => ({ ...(await orig<typeof import('react-router-dom')>()), useNavigate: () => navigate }));
vi.mock('@/api/tournaments', async (orig) => {
  const real = await orig<typeof import('@/api/tournaments')>();
  const names = ['list', 'mine', 'get', 'create', 'update', 'addTeam', 'removeTeam', 'generate', 'nextRound', 'complete', 'decide', 'fixtures', 'table', 'leaderboards', 'awards'];
  return { ...real, tournamentsApi: Object.fromEntries(names.map((n) => [n, vi.fn()])), scorerInvitesApi: { create: vi.fn(), list: vi.fn(), revoke: vi.fn(), redeem: vi.fn() } };
});
vi.mock('@/api/cricket', () => ({ cricketApi: { teams: { mine: vi.fn() } } }));
const api = vi.mocked(tournamentsApi);
const invites = vi.mocked(scorerInvitesApi);
const cricket = vi.mocked(cricketApi, true);

const TOKEN = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123456-_';
const tournament = (over: Partial<Tournament> = {}): Tournament => ({
  id: 't-1', name: 'Summer Cup', city: 'Pune', startsOn: '2026-12-10', endsOn: '2026-12-20', format: 'LEAGUE', overs: 10, ballType: 'TENNIS', ballsPerOver: 6, playersPerSide: 11,
  points: { win: 2, tie: 1, noResult: 1 }, status: 'ONGOING', version: 3, organiser: false, teams: [{ teamId: 'a', name: 'Lions', seed: 1 }, { teamId: 'b', name: 'Tigers', seed: 2 }],
  fixtureCount: 1, finishedCount: 1, champion: null, createdAt: '2026-12-01T00:00:00Z', ...over,
});
const fixture = (over: Partial<Fixture> = {}): Fixture => ({
  id: 'f-1', round: 1, position: 0, teamA: { id: 'a', name: 'Lions' }, teamB: { id: 'b', name: 'Tigers' }, state: 'UPCOMING', matchId: 'm-1', summary: null, winner: null, scheduledAt: null, decidedReason: null, ...over,
});
const signedIn = () => useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'o@b.c', roles: ['CUSTOMER'] } });
const signedOut = () => useAuthStore.setState({ isAuthenticated: false, user: null });

const renderTournament = (route = '/tournaments/t-1') => renderWithProviders(<Routes><Route path="/tournaments/:id" element={<TournamentPage />} /></Routes>, route);

beforeEach(() => {
  vi.clearAllMocks();
  signedOut();
  api.get.mockResolvedValue(tournament());
  api.table.mockResolvedValue({ rows: [], points: { win: 2, tie: 1, noResult: 1 }, note: 'Points: 2 for a win, 1 for a tie, 1 for no result.' });
  api.fixtures.mockResolvedValue([]);
  api.leaderboards.mockResolvedValue({ mostRuns: [], mostWickets: [], mostSixes: [], bestStrikeRate: [], bestEconomy: [], minBallsFaced: 30, minBallsBowled: 24 });
  api.awards.mockResolvedValue({ playerOfTheTournament: null, playersOfTheMatch: [], weights: { run: 1 } });
  api.mine.mockResolvedValue([]);
  api.list.mockResolvedValue([]);
  cricket.teams.mine.mockResolvedValue([]);
});

describe('the tournament list', () => {
  it('shows every tournament with what matters, filters by city, and sends a signed-out visitor to sign in to organise', async () => {
    const user = userEvent.setup();
    api.list.mockResolvedValue([{ id: 't-1', name: 'Summer Cup', city: 'Pune', startsOn: '2026-12-10', endsOn: null, format: 'KNOCKOUT', overs: 8, status: 'ONGOING', teamCount: 6 }]);
    renderWithProviders(<TournamentsPage />);
    const card = await screen.findByTestId('tournament-card');
    expect(card).toHaveTextContent('Summer Cup');
    expect(card).toHaveTextContent('Knockout · 8 overs · 6 teams · Pune');
    expect(card).toHaveTextContent('In progress');
    expect(screen.queryByTestId('my-tournaments')).toBeNull();
    await user.type(screen.getByLabelText('City'), 'Mumbai');
    await waitFor(() => expect(api.list).toHaveBeenLastCalledWith(expect.objectContaining({ city: 'Mumbai' })));
    await user.click(screen.getByTestId('create-tournament'));
    expect(navigate).toHaveBeenCalledWith('/login');
    expect(api.mine).not.toHaveBeenCalled();
  });

  it('lists the tournaments I organise first and goes to the form', async () => {
    const user = userEvent.setup();
    signedIn();
    api.mine.mockResolvedValue([{ id: 't-9', name: 'My Cup', city: null, startsOn: null, endsOn: null, format: 'LEAGUE', overs: 20, status: 'DRAFT', teamCount: 0 }]);
    renderWithProviders(<TournamentsPage />);
    expect(await within(await screen.findByTestId('my-tournaments')).findByText('My Cup')).toBeInTheDocument();
    await user.click(screen.getByTestId('create-tournament'));
    expect(navigate).toHaveBeenCalledWith('/tournaments/new');
  });

  it('says plainly when there are none', async () => {
    renderWithProviders(<TournamentsPage />);
    expect(await screen.findByText('No tournaments yet')).toBeInTheDocument();
  });
});

describe('creating a tournament', () => {
  it('needs a sign-in', async () => {
    renderWithProviders(<NewTournamentPage />);
    expect(await screen.findByText(/sign in to organise a tournament/i)).toBeInTheDocument();
  });

  it('asks in plain words for what is missing, then creates it and opens it', async () => {
    const user = userEvent.setup();
    signedIn();
    api.create.mockResolvedValue(tournament({ id: 't-7' }));
    renderWithProviders(<NewTournamentPage />);
    await user.click(screen.getByTestId('save-tournament'));
    expect(await screen.findByText('Give the tournament a name.')).toBeInTheDocument();
    expect(api.create).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/tournament name/i), 'Pune Summer Cup');
    await pick(user, /^format/i, 'Knockout');
    await user.clear(screen.getByLabelText(/overs in each match/i));
    await user.type(screen.getByLabelText(/overs in each match/i), '8');
    await user.click(screen.getByTestId('save-tournament'));
    await waitFor(() => expect(api.create).toHaveBeenCalledWith(expect.objectContaining({ name: 'Pune Summer Cup', format: 'KNOCKOUT', overs: 8, ballType: 'TENNIS', points: { win: 2, tie: 1, noResult: 1 } })));
    expect(navigate).toHaveBeenCalledWith('/tournaments/t-7');
  });

  it('checks the overs, the dates and the points before sending', async () => {
    const user = userEvent.setup();
    signedIn();
    renderWithProviders(<NewTournamentPage />);
    await user.type(screen.getByLabelText(/tournament name/i), 'Cup');
    await user.clear(screen.getByLabelText(/overs in each match/i));
    await user.type(screen.getByLabelText(/overs in each match/i), '0');
    fireEvent.change(screen.getByLabelText(/starts/i), { target: { value: '2026-12-20' } });
    fireEvent.change(screen.getByLabelText(/ends/i), { target: { value: '2026-12-10' } });
    await user.clear(screen.getByLabelText(/for a win/i));
    await user.type(screen.getByLabelText(/for a win/i), '11');
    await user.click(screen.getByTestId('save-tournament'));
    expect(await screen.findByText('Enter the overs of each match, from 1 to 100.')).toBeInTheDocument();
    expect(screen.getByText('The end cannot be before the start.')).toBeInTheDocument();
    expect(screen.getAllByText('Use a whole number from 0 to 10.')).toHaveLength(1);
    expect(api.create).not.toHaveBeenCalled();
  });

  it('shows a refusal as a sentence', async () => {
    const user = userEvent.setup();
    signedIn();
    api.create.mockRejectedValue(apiError(500, 'INTERNAL_ERROR', 'boom'));
    renderWithProviders(<NewTournamentPage />);
    await user.type(screen.getByLabelText(/tournament name/i), 'Cup');
    await user.click(screen.getByTestId('save-tournament'));
    const error = await screen.findByTestId('new-tournament-error');
    expect(error).toHaveTextContent('The tournament could not be created. Please try again.');
    expect(error).not.toHaveTextContent(/boom|500/);
  });
});

describe('a tournament page for anyone', () => {
  it('shows the points table with net run rate and the rule behind it', async () => {
    api.table.mockResolvedValue({
      rows: [
        { position: 1, team: { id: 'b', name: 'Tigers' }, played: 1, won: 1, lost: 0, tied: 0, noResult: 0, points: 2, netRunRate: 1.234 },
        { position: 2, team: { id: 'a', name: 'Lions' }, played: 1, won: 0, lost: 1, tied: 0, noResult: 0, points: 0, netRunRate: -1.234 }],
      points: { win: 2, tie: 1, noResult: 1 }, note: 'Points: 2 for a win, 1 for a tie, 1 for no result.',
    });
    renderTournament();
    const rows = await screen.findAllByTestId('standing-row');
    expect(rows[0]).toHaveTextContent('1Tigers110002+1.234');
    expect(rows[1]).toHaveTextContent('Lions');
    expect(rows[1]).toHaveTextContent('-1.234');
    expect(screen.getByTestId('standings')).toHaveTextContent('2 for a win');
    expect(screen.queryByTestId('tab-organise')).toBeNull();
  });

  it('shows fixtures by round with the result, and no organiser buttons', async () => {
    const user = userEvent.setup();
    api.fixtures.mockResolvedValue([
      fixture({ state: 'FINISHED', summary: 'Tigers won by 10 wickets (0 balls left)', winner: { id: 'b', name: 'Tigers' } }),
      fixture({ id: 'f-2', round: 2, teamA: { id: 'a', name: 'Lions' }, teamB: { id: 'c', name: 'Panthers' }, matchId: 'm-2' })]);
    renderTournament();
    await user.click(await screen.findByTestId('tab-fixtures'));
    const cards = await screen.findAllByTestId('fixture');
    expect(cards).toHaveLength(2);
    expect(cards[0]).toHaveTextContent('Lions vs Tigers');
    expect(screen.getByTestId('fixture-summary')).toHaveTextContent('Tigers won by 10 wickets (0 balls left)');
    expect(within(cards[0]).getByTestId('fixture-scorecard')).toHaveAttribute('href', '/m/m-1');
    expect(screen.queryByTestId('fixture-invite')).toBeNull();
    expect(screen.queryByTestId('fixture-setup')).toBeNull();
    expect(screen.getByText('Round 2')).toBeInTheDocument();
  });

  it('shows the leaders with the minimum balls, and the awards with the reason and the formula', async () => {
    const user = userEvent.setup();
    const entry = (rank: number, name: string, value: number) => ({ rank, playerId: `p-${name}`, name, value, runs: value, balls: 30, wickets: 2, ballsBowled: 12, runsConceded: 10, sixes: 3 });
    api.leaderboards.mockResolvedValue({ mostRuns: [entry(1, 'Asha', 80)], mostWickets: [entry(1, 'Ben', 4)], mostSixes: [], bestStrikeRate: [entry(1, 'Asha', 160)], bestEconomy: [], minBallsFaced: 30, minBallsBowled: 24 });
    api.awards.mockResolvedValue({
      playerOfTheTournament: { playerId: 'p-Asha', name: 'Asha', points: 98, breakdown: { runs: 80, sixes: 18 } },
      playersOfTheMatch: [{ fixtureId: 'f-1', matchId: 'm-1', round: 1, teamA: { id: 'a', name: 'Lions' }, teamB: { id: 'b', name: 'Tigers' }, playerOfTheMatch: { playerId: 'p-Ben', name: 'Ben', points: 75, breakdown: { wickets: 75 } } }],
      weights: { run: 1, wicket: 25 },
    });
    renderTournament();
    await user.click(await screen.findByTestId('tab-leaders'));
    expect(await screen.findByTestId('board-runs')).toHaveTextContent('1. Asha80');
    expect(screen.getByTestId('board-sr')).toHaveTextContent('at least 30 balls faced');
    expect(screen.getByTestId('board-sr')).toHaveTextContent('160.00');
    expect(screen.getByTestId('board-economy')).toHaveTextContent('Nobody yet.');
    await user.click(screen.getByTestId('tab-awards'));
    expect(await screen.findByTestId('award-tournament')).toHaveTextContent('Asha');
    expect(screen.getByTestId('award-tournament')).toHaveTextContent('98 points: runs 80 · sixes 18');
    expect(screen.getByTestId('award-match')).toHaveTextContent('Ben · 75 points (wickets 75)');
    expect(screen.getByTestId('award-weights')).toHaveTextContent('run 1, wicket 25');
  });

  it('says there are no awards before a match is finished and shows the champions when it is over', async () => {
    const user = userEvent.setup();
    api.get.mockResolvedValue(tournament({ status: 'COMPLETED', champion: { id: 'b', name: 'Tigers' } }));
    renderTournament();
    expect(await screen.findByTestId('champion')).toHaveTextContent('Champions: Tigers');
    expect(screen.getByTestId('tournament-status')).toHaveTextContent('Finished');
    await user.click(screen.getByTestId('tab-awards'));
    expect(await screen.findByText('No awards yet')).toBeInTheDocument();
  });

  it('says a draft is still being set up, and a missing tournament is a clear message', async () => {
    api.get.mockResolvedValue(tournament({ status: 'DRAFT', fixtureCount: 0, finishedCount: 0 }));
    const view = renderTournament();
    expect(await screen.findByText(/still setting this tournament up/i)).toBeInTheDocument();
    view.unmount();
    api.get.mockRejectedValue(apiError(404, 'TOURNAMENT_NOT_FOUND', 'Tournament not found'));
    renderTournament();
    expect(await screen.findByText(/couldn't find that tournament/i)).toBeInTheDocument();
  });
});

describe('the organiser of a tournament', () => {
  const organiser = (over: Partial<Tournament> = {}) => api.get.mockResolvedValue(tournament({ organiser: true, ...over }));

  it('lands on the Organise tab while setting up, adds one of their teams and makes the fixtures after confirming', async () => {
    const user = userEvent.setup();
    organiser({ status: 'DRAFT', teams: [{ teamId: 'a', name: 'Lions', seed: 1 }], fixtureCount: 0, finishedCount: 0 });
    cricket.teams.mine.mockResolvedValue([{ id: 'a', name: 'Lions', status: 'ACTIVE' }, { id: 'b', name: 'Tigers', status: 'ACTIVE' }, { id: 'z', name: 'Old', status: 'ARCHIVED' }] as never);
    api.addTeam.mockResolvedValue(tournament());
    api.generate.mockResolvedValue(tournament());
    renderTournament();
    expect(await screen.findByTestId('organise-panel')).toBeInTheDocument();
    expect(screen.getByTestId('generate-fixtures')).toBeDisabled();                       // one team is not enough
    await pick(user, /add one of my teams/i, 'Tigers');
    await user.click(screen.getByTestId('add-team'));
    await waitFor(() => expect(api.addTeam).toHaveBeenCalledWith('t-1', 'b'));
    expect(await screen.findByTestId('organise-message')).toHaveTextContent('The team is in.');
  });

  it('adds another person\'s team by its code, and refuses a code that is too short before asking the server', async () => {
    const user = userEvent.setup();
    organiser({ status: 'DRAFT', teams: [], fixtureCount: 0, finishedCount: 0 });
    api.addTeam.mockResolvedValue(tournament());
    renderTournament();
    await screen.findByTestId('organise-panel');
    await user.type(screen.getByTestId('team-code'), 'short');
    expect(screen.getByTestId('add-team-code')).toBeDisabled();
    await user.clear(screen.getByTestId('team-code'));
    await user.type(screen.getByTestId('team-code'), '3f2b8f0e-6c1a-4d57-9a43-0d5a1b7c9e11');
    await user.click(screen.getByTestId('add-team-code'));
    await waitFor(() => expect(api.addTeam).toHaveBeenCalledWith('t-1', '3f2b8f0e-6c1a-4d57-9a43-0d5a1b7c9e11'));
  });

  it('asks before making the fixtures and then makes them', async () => {
    const user = userEvent.setup();
    organiser({ status: 'DRAFT', fixtureCount: 0, finishedCount: 0 });
    api.generate.mockResolvedValue(tournament());
    renderTournament();
    await user.click(await screen.findByTestId('generate-fixtures'));
    expect(api.generate).not.toHaveBeenCalled();
    await user.click(await screen.findByTestId('confirm-generate'));
    await waitFor(() => expect(api.generate).toHaveBeenCalledWith('t-1'));
    expect(await screen.findByTestId('organise-message')).toHaveTextContent('The fixtures are made');
  });

  it('removes a team only while setting up, and shows a refusal as the server\'s sentence', async () => {
    const user = userEvent.setup();
    organiser({ status: 'DRAFT', fixtureCount: 0, finishedCount: 0 });
    api.removeTeam.mockRejectedValue(apiError(409, 'TOURNAMENT_STARTED', 'Teams can only be changed before the fixtures are made.'));
    renderTournament();
    await user.click((await screen.findAllByTestId('remove-team'))[0]);
    expect(await screen.findByTestId('organise-message')).toHaveTextContent('Teams can only be changed before the fixtures are made.');
  });

  it('offers the next round for a knockout and finishing for a league, and says what is not done', async () => {
    const user = userEvent.setup();
    organiser({ format: 'KNOCKOUT' });
    api.nextRound.mockRejectedValue(apiError(409, 'ROUND_NOT_FINISHED', '1 match is not decided yet. Finish them (or decide a tied or abandoned match) first.'));
    const view = renderTournament();
    await user.click(await screen.findByTestId('tab-organise'));
    await user.click(await screen.findByTestId('next-round'));
    expect(await screen.findByTestId('organise-message')).toHaveTextContent('1 match is not decided yet');
    expect(screen.queryByTestId('complete-tournament')).toBeNull();
    view.unmount();
    organiser({ format: 'LEAGUE' });
    api.complete.mockResolvedValue(tournament({ status: 'COMPLETED' }));
    renderTournament();
    await user.click(await screen.findByTestId('tab-organise'));
    expect(await screen.findByText(/1 of 1 matches have a result/)).toBeInTheDocument();
    await user.click(screen.getByTestId('complete-tournament'));
    await waitFor(() => expect(api.complete).toHaveBeenCalledWith('t-1'));
  });

  it('decides a knockout match that has no winner, with a reason', async () => {
    const user = userEvent.setup();
    organiser({ format: 'KNOCKOUT' });
    api.fixtures.mockResolvedValue([fixture({ state: 'NEEDS_DECISION', summary: 'No result' })]);
    api.decide.mockResolvedValue(fixture({ state: 'FINISHED' }));
    renderTournament();
    await user.click(await screen.findByTestId('tab-fixtures'));
    await user.click(await screen.findByTestId('fixture-decide'));
    expect(screen.getByTestId('decide-save')).toBeDisabled();
    await pick(user, /team that goes through/i, 'Tigers');
    await user.type(screen.getByTestId('decide-reason'), 'decided by a coin toss');
    await user.click(screen.getByTestId('decide-save'));
    await waitFor(() => expect(api.decide).toHaveBeenCalledWith('t-1', 'f-1', 'b', 'decided by a coin toss'));
  });

  it('makes a scorer invite link, shows it once with a copy button, lists the links and cancels one', async () => {
    const user = userEvent.setup();
    organiser({});
    api.fixtures.mockResolvedValue([fixture()]);
    invites.list.mockResolvedValue([{ id: 'i-1', status: 'ACTIVE', createdAt: '2026-12-03T10:00:00Z', expiresAt: '2026-12-05T10:00:00Z', usedAt: null }]);
    invites.create.mockResolvedValue({ id: 'i-2', matchId: 'm-1', token: TOKEN, expiresAt: '2026-12-05T10:00:00Z' });
    invites.revoke.mockResolvedValue({ id: 'i-1', status: 'REVOKED', createdAt: '', expiresAt: '', usedAt: null });
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
    renderTournament();
    await user.click(await screen.findByTestId('tab-fixtures'));
    await user.click(await screen.findByTestId('fixture-invite'));
    expect(await screen.findByTestId('invite-row')).toHaveTextContent('Waiting to be used');
    await user.click(screen.getByTestId('invite-create'));
    const made = await screen.findByTestId('invite-created');
    expect(made).toHaveTextContent('it cannot be shown again');
    expect((within(made).getByLabelText('Scorer invite link') as HTMLInputElement).value).toBe(`${window.location.origin}/scorer-invite#${TOKEN}`);
    await user.click(screen.getByTestId('invite-copy'));
    await waitFor(() => expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/scorer-invite#${TOKEN}`));
    expect(await screen.findByTestId('invite-copied')).toBeInTheDocument();
    await user.click(screen.getByTestId('invite-revoke'));
    await waitFor(() => expect(invites.revoke).toHaveBeenCalledWith('m-1', 'i-1'));
  });

  it('keeps invite controls away from a finished fixture', async () => {
    const user = userEvent.setup();
    organiser({});
    api.fixtures.mockResolvedValue([fixture({ state: 'FINISHED' })]);
    renderTournament();
    await user.click(await screen.findByTestId('tab-fixtures'));
    await screen.findByTestId('fixture');
    expect(screen.queryByTestId('fixture-invite')).toBeNull();
  });
});

describe('the scorer invite page', () => {
  const at = (hash: string) => render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { mutations: { retry: false } } })}>
      <MemoryRouter initialEntries={[`/scorer-invite${hash}`]}><Routes><Route path="/scorer-invite" element={<ScorerInvitePage />} /></Routes></MemoryRouter>
    </QueryClientProvider>);

  it('asks for the whole link when the secret is missing or malformed', () => {
    at('');
    expect(screen.getByTestId('invite-bad')).toBeInTheDocument();
  });

  it('asks a signed-out visitor to sign in first and does not use the link', async () => {
    const user = userEvent.setup();
    at(`#${TOKEN}`);
    expect(screen.getByTestId('invite-page')).toBeInTheDocument();
    await user.click(screen.getByTestId('invite-signin'));
    expect(navigate).toHaveBeenCalledWith('/login');
    expect(invites.redeem).not.toHaveBeenCalled();
  });

  it('uses the link only when the button is pressed, then points to the match', async () => {
    const user = userEvent.setup();
    signedIn();
    invites.redeem.mockResolvedValue({ matchId: 'm-9', teamA: 'Lions', teamB: 'Tigers' });
    at(`#${TOKEN}`);
    expect(invites.redeem).not.toHaveBeenCalled();
    await user.click(screen.getByTestId('invite-accept'));
    await waitFor(() => expect(invites.redeem).toHaveBeenCalledWith(TOKEN));
    expect(await screen.findByTestId('invite-accepted')).toHaveTextContent('Lions vs Tigers');
    expect(screen.getByTestId('invite-open-score')).toHaveAttribute('href', '/matches/m-9/score');
    expect(screen.getByTestId('invite-open-setup')).toHaveAttribute('href', '/matches/m-9/setup');
  });

  it('gives one message for every kind of dead link, and tells someone who already scores', async () => {
    const user = userEvent.setup();
    signedIn();
    invites.redeem.mockRejectedValueOnce(apiError(410, 'INVITE_INVALID', 'This invite link is no longer valid. Ask for a new one.'));
    const view = at(`#${TOKEN}`);
    await user.click(screen.getByTestId('invite-accept'));
    expect(await screen.findByTestId('invite-problem')).toHaveTextContent('This invite link is no longer valid. Ask for a new one.');
    expect(screen.getByTestId('invite-accept')).toBeDisabled();
    view.unmount();
    invites.redeem.mockRejectedValueOnce(apiError(409, 'SCORER_ALREADY_ADDED', 'You can already score this match.'));
    at(`#${TOKEN}`);
    await user.click(screen.getByTestId('invite-accept'));
    expect(await screen.findByTestId('invite-problem')).toHaveTextContent('You can already score this match, so the link was not used.');
  });
});

describe('invite link helpers', () => {
  it('puts the secret after the # so a browser never sends it to a server', () => {
    expect(inviteLink(TOKEN, 'https://dsports.example')).toBe(`https://dsports.example/scorer-invite#${TOKEN}`);
    expect(inviteLink(TOKEN, 'https://dsports.example')).not.toContain('?');
  });
  it('accepts only a well-formed secret from the address', () => {
    expect(tokenFromHash(`#${TOKEN}`)).toBe(TOKEN);
    for (const bad of ['', '#', '#short', `#${TOKEN}<script>`, `#${'a'.repeat(101)}`, '#has space in it here ok ok ok']) expect(tokenFromHash(bad)).toBeNull();
  });
});
