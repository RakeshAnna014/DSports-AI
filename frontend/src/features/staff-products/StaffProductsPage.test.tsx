import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '@/test/render';
import StaffProductsPage from './StaffProductsPage';
import { staffProductsApi, type StaffProductRow } from '@/api/staffProducts';
import { catalogApi } from '@/api/catalog';
import { useAuthStore } from '@/store/authStore';

const navigate = vi.fn();
vi.mock('react-router-dom', async (orig) => ({ ...(await orig<typeof import('react-router-dom')>()), useNavigate: () => navigate }));
vi.mock('@/api/staffProducts', async (orig) => {
  const real = await orig<typeof import('@/api/staffProducts')>();
  return { ...real, staffProductsApi: { overview: vi.fn(), duplicate: vi.fn(), archive: vi.fn(), history: vi.fn() } };
});
vi.mock('@/api/catalog', () => ({ catalogApi: { getSports: vi.fn(), getBrands: vi.fn() } }));
const api = vi.mocked(staffProductsApi);
const catalog = vi.mocked(catalogApi);

const row = (over: Partial<StaffProductRow> = {}): StaffProductRow => ({
  id: 'p-1', sku: 'BAT-1', name: 'Willow Bat', status: 'PUBLISHED', sport: 'Cricket', brand: 'SG', variantLabel: 'Size 5', mrp: 1500, sellingPrice: 1299,
  availableQuantity: 20, reorderLevel: 5, lowStock: false, imageUrl: null, updatedAt: '2026-12-01T10:00:00Z', ...over,
});

describe('StaffProductsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'a@b.c', roles: ['CUSTOMER', 'CATALOG_MANAGER'] } });
    catalog.getSports.mockResolvedValue([{ id: 's-1', name: 'Cricket' } as never]);
    catalog.getBrands.mockResolvedValue([{ id: 'b-1', name: 'SG' } as never]);
    api.overview.mockResolvedValue({ items: [row(), row({ id: 'p-2', name: 'Spare Grip', sku: 'GRIP-1', status: 'DRAFT', variantLabel: null, availableQuantity: 2, lowStock: true })], total: 2, page: 0, size: 25 });
  });

  it('is for product staff only: a customer sees nothing and nothing is loaded', async () => {
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-2', email: 'c@b.c', roles: ['CUSTOMER'] } });
    renderWithProviders(<StaffProductsPage />);
    expect(await screen.findByText(/product staff only/i)).toBeInTheDocument();
    expect(api.overview).not.toHaveBeenCalled();
  });

  it('lists every product with its status, price and stock, and marks low stock', async () => {
    renderWithProviders(<StaffProductsPage />);
    const rows = await screen.findAllByTestId('staff-product-row');
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('Willow Bat · Size 5');
    expect(rows[0]).toHaveTextContent('Published');
    expect(rows[0]).toHaveTextContent('₹1,299');
    expect(within(rows[0]).queryByTestId('low-stock-badge')).toBeNull();
    expect(rows[1]).toHaveTextContent('Draft');
    expect(within(rows[1]).getByTestId('low-stock-badge')).toHaveTextContent('Low stock');
  });

  it('searches and filters on the server', async () => {
    const user = userEvent.setup();
    renderWithProviders(<StaffProductsPage />);
    await screen.findAllByTestId('staff-product-row');
    await user.type(screen.getByLabelText(/search by name or sku/i), 'grip');
    await waitFor(() => expect(api.overview).toHaveBeenLastCalledWith(expect.objectContaining({ search: 'grip' })));
    await user.click(screen.getByLabelText(/low stock only/i));
    await waitFor(() => expect(api.overview).toHaveBeenLastCalledWith(expect.objectContaining({ search: 'grip', lowStock: true })));
  });

  it('says so when nothing matches, and when there are no products yet', async () => {
    api.overview.mockResolvedValue({ items: [], total: 0, page: 0, size: 25 });
    const user = userEvent.setup();
    renderWithProviders(<StaffProductsPage />);
    expect(await screen.findByText('No products yet')).toBeInTheDocument();
    await user.type(screen.getByLabelText(/search by name or sku/i), 'zzz');
    expect(await screen.findByText('No products match')).toBeInTheDocument();
  });

  it('edits, copies and opens the history of a product', async () => {
    const user = userEvent.setup();
    api.duplicate.mockResolvedValue({ product: { id: 'p-9' } } as never);
    api.history.mockResolvedValue([{ id: 'h-1', productId: 'p-1', actorId: 'abcdef12-0000', action: 'PRICE_CHANGED', occurredAt: '2026-12-01T10:00:00Z',
      changes: { sellingPrice: { before: '1299.00', after: '1399.00' }, currency: { before: 'INR', after: 'INR' } } }]);
    renderWithProviders(<StaffProductsPage />);
    const first = (await screen.findAllByTestId('staff-product-row'))[0];
    await user.click(within(first).getByTestId('edit-product'));
    expect(navigate).toHaveBeenCalledWith('/staff/products/p-1/edit');
    await user.click(within(first).getByTestId('duplicate-product'));
    await waitFor(() => expect(navigate).toHaveBeenCalledWith('/staff/products/p-9/edit'));
    await user.click(within(first).getByTestId('product-history'));
    const history = await screen.findByTestId('history-list');
    expect(history).toHaveTextContent('Price changed');
    expect(history).toHaveTextContent('Price: 1299.00 → 1399.00');
    expect(history).not.toHaveTextContent('currency');
  });

  it('asks before archiving, then archives and says so', async () => {
    const user = userEvent.setup();
    api.archive.mockResolvedValue({} as never);
    renderWithProviders(<StaffProductsPage />);
    const first = (await screen.findAllByTestId('staff-product-row'))[0];
    await user.click(within(first).getByTestId('archive-product'));
    expect(await screen.findByText(/disappear from the shop and from the AI assistant/i)).toBeInTheDocument();
    expect(api.archive).not.toHaveBeenCalled();
    await user.click(screen.getByTestId('confirm-archive'));
    await waitFor(() => expect(api.archive).toHaveBeenCalledWith('p-1'));
    expect(await screen.findByTestId('staff-products-message')).toHaveTextContent('Willow Bat is archived');
  });

  it('shows no Archive button for an archived product', async () => {
    api.overview.mockResolvedValue({ items: [row({ status: 'ARCHIVED' })], total: 1, page: 0, size: 25 });
    renderWithProviders(<StaffProductsPage />);
    const only = await screen.findByTestId('staff-product-row');
    expect(within(only).queryByTestId('archive-product')).toBeNull();
  });
});
