import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '@/test/render';
import { apiError } from '@/test/venueFixtures';
import CommunityPage from './CommunityPage';
import AdminCommunityPage from './AdminCommunityPage';
import { communityApi, type Post } from '@/api/community';
import { useAuthStore } from '@/store/authStore';

vi.mock('@/api/community', async (orig) => {
  const real = await orig<typeof import('@/api/community')>();
  return { ...real, communityApi: { browse: vi.fn(), create: vi.fn(), mine: vi.fn(), close: vi.fn(), respond: vi.fn(), report: vi.fn(), follows: vi.fn(), follow: vi.fn(), unfollow: vi.fn(), feed: vi.fn(),
    admin: { reports: vi.fn(), hide: vi.fn(), unhide: vi.fn() } } };
});
const api = vi.mocked(communityApi, true);

const post = (over: Partial<Post> = {}): Post => ({ id: 'p-1', kind: 'OPPONENT', sport: 'Cricket', city: 'Pune', playDate: '2026-12-20', note: 'Friendly match', authorName: 'Asha Rao', status: 'ACTIVE',
  expiresAt: '2026-12-21T00:00:00Z', responses: 0, mine: false, responded: false, ...over });
const signedIn = () => useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'a@b.c', roles: ['CUSTOMER'] } });
const signedOut = () => useAuthStore.setState({ isAuthenticated: false, user: null });

beforeEach(() => {
  vi.clearAllMocks();
  signedOut();
  api.browse.mockResolvedValue([post()]);
  api.mine.mockResolvedValue([]);
  api.feed.mockResolvedValue([]);
  api.follows.mockResolvedValue([]);
});

describe('Community page', () => {
  it('lets a guest read the posts but asks them to sign in to respond, and never shows a form', async () => {
    renderWithProviders(<CommunityPage />, '/community');
    expect(await screen.findByText(/Looking for an opponent/i)).toBeInTheDocument();
    expect(screen.getByText(/posted by Asha Rao/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /sign in to respond/i })).toBeInTheDocument();
    expect(screen.queryByTestId('post-form')).not.toBeInTheDocument();
    expect(screen.queryByTestId('tab-feed')).not.toBeInTheDocument();
  });

  it('filters by what the person is looking for and by city', async () => {
    renderWithProviders(<CommunityPage />, '/community');
    await screen.findByTestId('post-card');
    await userEvent.type(screen.getByTestId('filter-city'), 'Goa');
    await waitFor(() => expect(api.browse).toHaveBeenLastCalledWith({ kind: undefined, city: 'Goa' }));
  });

  it('posts what you are looking for, warns not to share contact details, and shows the server\'s own refusal', async () => {
    signedIn();
    api.create.mockRejectedValueOnce(apiError(400, 'VALIDATION_ERROR', 'Keep the note under 300 characters, without links, e-mail addresses or phone numbers.'));
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('post-new'));
    expect(screen.getByText(/Do not put phone numbers, e-mail addresses or links here/)).toBeInTheDocument();
    await userEvent.type(screen.getByTestId('post-city'), 'Pune');
    await userEvent.type(screen.getByTestId('post-date'), '2026-12-20');
    await userEvent.type(screen.getByTestId('post-name'), 'Asha Rao');
    await userEvent.type(screen.getByTestId('post-note'), 'call 9876543210');
    await userEvent.click(screen.getByTestId('post-submit'));
    expect(await screen.findByTestId('post-error')).toHaveTextContent(/without links, e-mail addresses or phone numbers/);
    expect(api.create).toHaveBeenCalledWith(expect.objectContaining({ kind: 'OPPONENT', city: 'Pune', authorName: 'Asha Rao', playDate: '2026-12-20' }));
  });

  it('sends one response with a name and a short note, then shows "You responded"', async () => {
    signedIn();
    api.respond.mockResolvedValue(undefined);
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('respond-open'));
    expect(screen.getByText(/Only Asha Rao will see your name and note. It is not a chat/)).toBeInTheDocument();
    await userEvent.type(screen.getByTestId('respond-name'), 'Ben Roy');
    await userEvent.type(screen.getByTestId('respond-note'), 'Free after 4pm');
    api.browse.mockResolvedValue([post({ responded: true })]);
    await userEvent.click(screen.getByTestId('respond-send'));
    await waitFor(() => expect(api.respond).toHaveBeenCalledWith('p-1', { name: 'Ben Roy', message: 'Free after 4pm' }));
    expect(await screen.findByText('You responded')).toBeInTheDocument();
  });

  it('shows a refused second response as the server\'s sentence', async () => {
    signedIn();
    api.respond.mockRejectedValue(apiError(409, 'ALREADY_DONE', 'You already responded to this post.'));
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('respond-open'));
    await userEvent.type(screen.getByTestId('respond-name'), 'Ben Roy');
    await userEvent.click(screen.getByTestId('respond-send'));
    expect(await screen.findByText('You already responded to this post.')).toBeInTheDocument();
  });

  it('reports a post with a reason, and does not offer reporting on your own post', async () => {
    signedIn();
    api.report.mockResolvedValue(undefined);
    api.browse.mockResolvedValue([post(), post({ id: 'p-2', mine: true, responses: 2 })]);
    renderWithProviders(<CommunityPage />, '/community');
    const cards = await screen.findAllByTestId('post-card');
    expect(within(cards[1]).queryByTestId('report-open')).not.toBeInTheDocument();
    expect(within(cards[1]).getByText(/Your post · 2 responses/)).toBeInTheDocument();
    await userEvent.click(within(cards[0]).getByTestId('report-open'));
    await userEvent.click(screen.getByTestId('report-send'));
    await waitFor(() => expect(api.report).toHaveBeenCalledWith('p-1', { reason: 'SPAM', detail: undefined }));
  });

  it('shows my posts with the responses and lets me close one', async () => {
    signedIn();
    api.mine.mockResolvedValue([{ post: post({ mine: true, responses: 1 }), responses: [{ name: 'Ben Roy', message: 'Free after 4pm', at: '2026-12-03T10:00:00Z' }] }]);
    api.close.mockResolvedValue(post({ status: 'CLOSED' }));
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('tab-mine'));
    expect(await screen.findByTestId('response')).toHaveTextContent('Ben Roy: Free after 4pm');
    await userEvent.click(screen.getByTestId('close-post'));
    await waitFor(() => expect(api.close).toHaveBeenCalled());
    expect(api.close.mock.calls[0][0]).toBe('p-1');
  });

  it('shows the feed with results and followed items, and unfollows', async () => {
    signedIn();
    api.follows.mockResolvedValue([{ type: 'TEAM', targetId: 't-1', name: 'Lions' }]);
    api.feed.mockResolvedValue([{ type: 'RESULT', at: '2026-12-03T10:00:00Z', text: 'Lions v Tigers: Lions won by 5 runs', matchId: 'm-1', post: null }]);
    api.unfollow.mockResolvedValue(undefined);
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('tab-feed'));
    expect(await screen.findByTestId('feed-result')).toHaveTextContent('Lions won by 5 runs');
    await userEvent.click(within(screen.getByTestId('followed')).getByTestId('CancelIcon'));
    await waitFor(() => expect(api.unfollow).toHaveBeenCalledWith('TEAM', 't-1'));
  });

  it('tells a new person with no follows what to do', async () => {
    signedIn();
    renderWithProviders(<CommunityPage />, '/community');
    await userEvent.click(await screen.findByTestId('tab-feed'));
    expect(await screen.findByText(/Follow teams from a tournament table/)).toBeInTheDocument();
  });
});

describe('Admin community page', () => {
  const reported = (status: Post['status']) => ({ post: post({ status }), hiddenReason: status === 'HIDDEN' ? 'Hidden automatically after 3 reports; waiting for a person to review it.' : null, reports: 3,
    lines: [{ reason: 'SPAM' as const, detail: 'advert', at: '2026-12-03T10:00:00Z' }] });

  it('lists reports without naming reporters and hides a visible post only with a reason', async () => {
    api.admin.reports.mockResolvedValue([reported('ACTIVE')]);
    api.admin.hide.mockResolvedValue(post({ status: 'HIDDEN' }));
    renderWithProviders(<AdminCommunityPage />, '/admin/community');
    expect(await screen.findByText(/Spam or advert: advert/)).toBeInTheDocument();
    expect(screen.getByTestId('hide')).toBeDisabled();
    await userEvent.type(screen.getByTestId('hide-reason'), 'Looks like an advert');
    await userEvent.click(screen.getByTestId('hide'));
    await waitFor(() => expect(api.admin.hide).toHaveBeenCalledWith('p-1', 'Looks like an advert'));
  });

  it('restores a hidden post', async () => {
    api.admin.reports.mockResolvedValue([reported('HIDDEN')]);
    api.admin.unhide.mockResolvedValue(post());
    renderWithProviders(<AdminCommunityPage />, '/admin/community');
    expect(await screen.findByText(/waiting for a person to review it/)).toBeInTheDocument();
    await userEvent.click(screen.getByTestId('unhide'));
    await waitFor(() => expect(api.admin.unhide).toHaveBeenCalledWith('p-1'));
  });

  it('shows an empty state', async () => {
    api.admin.reports.mockResolvedValue([]);
    renderWithProviders(<AdminCommunityPage />, '/admin/community');
    expect(await screen.findByText('Nothing reported')).toBeInTheDocument();
  });
});
