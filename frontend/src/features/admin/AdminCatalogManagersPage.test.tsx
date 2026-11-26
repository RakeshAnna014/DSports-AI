import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '@/test/render';
import AdminCatalogManagersPage from './AdminCatalogManagersPage';
import { catalogManagersApi } from '@/api/catalogManagers';
import { useAuthStore } from '@/store/authStore';
import { apiError } from '@/test/venueFixtures';

vi.mock('@/api/catalogManagers', async (orig) => {
  const real = await orig<typeof import('@/api/catalogManagers')>();
  return { ...real, catalogManagersApi: { list: vi.fn(), grant: vi.fn(), remove: vi.fn(), audit: vi.fn() } };
});
const api = vi.mocked(catalogManagersApi);

const MANAGER = { id: 'm-1', email: 'asha@example.com', firstName: 'Asha', lastName: 'Rao', grantedAt: '2026-11-26T10:00:00Z' };

describe('AdminCatalogManagersPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'admin-1', email: 'admin@b.c', roles: ['CUSTOMER', 'ADMIN'] } });
    api.list.mockResolvedValue([MANAGER]);
    api.audit.mockResolvedValue([{ id: 'a-1', actorId: 'admin-1', targetId: 'm-1', targetEmail: 'asha@example.com', action: 'GRANTED', occurredAt: '2026-11-26T10:00:00Z' }]);
  });

  it('is for administrators only: a catalog manager cannot hand out the role and nothing is loaded', async () => {
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'a@b.c', roles: ['CUSTOMER', 'CATALOG_MANAGER'] } });
    renderWithProviders(<AdminCatalogManagersPage />);
    expect(await screen.findByText(/administrators only/i)).toBeInTheDocument();
    expect(api.list).not.toHaveBeenCalled();
  });

  it('lists the managers and the audit log, naming the signed-in administrator as "you"', async () => {
    renderWithProviders(<AdminCatalogManagersPage />);
    expect(await screen.findByTestId('manager-row')).toHaveTextContent('asha@example.com');
    expect(await screen.findByTestId('manager-audit')).toHaveTextContent('Role given to asha@example.com by you');
  });

  it('gives the role by email and says they must sign in again', async () => {
    const user = userEvent.setup();
    api.grant.mockResolvedValue({ id: 'm-2', email: 'ben@example.com', changed: true });
    renderWithProviders(<AdminCatalogManagersPage />);
    await user.type(await screen.findByLabelText(/email of a registered user/i), 'ben@example.com');
    await user.click(screen.getByTestId('grant-manager'));
    await waitFor(() => expect(api.grant).toHaveBeenCalledWith('ben@example.com'));
    expect(await screen.findByTestId('managers-message')).toHaveTextContent(/ben@example.com is now a catalog manager.*sign in again/i);
  });

  it.each([
    ['USER_NOT_REGISTERED', 404, 'Ask them to register first'],
    ['CANNOT_CHANGE_OWN_ROLE', 403, 'You cannot give the role to yourself'],
  ])('explains %s in plain words', async (code, status, text) => {
    const user = userEvent.setup();
    api.grant.mockRejectedValueOnce(apiError(status, code, 'x'));
    renderWithProviders(<AdminCatalogManagersPage />);
    await user.type(await screen.findByLabelText(/email of a registered user/i), 'someone@example.com');
    await user.click(screen.getByTestId('grant-manager'));
    await waitFor(() => expect(screen.getByTestId('managers-message')).toHaveTextContent(text));
  });

  it('asks before removing the role', async () => {
    const user = userEvent.setup();
    api.remove.mockResolvedValue(undefined);
    renderWithProviders(<AdminCatalogManagersPage />);
    await user.click(await screen.findByTestId('remove-manager'));
    expect(api.remove).not.toHaveBeenCalled();
    await user.click(await screen.findByTestId('confirm-remove-manager'));
    await waitFor(() => expect(api.remove).toHaveBeenCalledWith('m-1'));
  });
});
