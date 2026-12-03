import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '@/test/render';
import { apiError } from '@/test/venueFixtures';
import BulkAddPage from './BulkAddPage';
import { staffProductsApi, type BulkReport } from '@/api/staffProducts';
import { useAuthStore } from '@/store/authStore';

const navigate = vi.fn();
vi.mock('react-router-dom', async (orig) => ({ ...(await orig<typeof import('react-router-dom')>()), useNavigate: () => navigate }));
vi.mock('@/api/staffProducts', async (orig) => {
  const real = await orig<typeof import('@/api/staffProducts')>();
  return { ...real, staffProductsApi: { bulk: vi.fn(), bulkTemplate: vi.fn() } };
});
const api = vi.mocked(staffProductsApi);

const csv = (name = 'products.csv', size = 100) => new File(['x'.repeat(size)], name, { type: name.endsWith('.csv') ? 'text/csv' : 'application/vnd.ms-excel' });
const choose = (file: File) => fireEvent.change(screen.getByTestId('bulk-input'), { target: { files: [file] } });
const report = (over: Partial<BulkReport> = {}): BulkReport => ({
  committed: false, created: 0, okRows: 2, problemRows: 0, fileProblems: [], rows: [
    { row: 2, name: 'Bat', status: 'OK', problems: [], productId: null }, { row: 3, name: 'Ball', status: 'OK', problems: [], productId: null }], ...over,
});

describe('BulkAddPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'a@b.c', roles: ['CUSTOMER', 'CATALOG_MANAGER'] } });
  });

  it('is for product staff only', async () => {
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-2', email: 'c@b.c', roles: ['CUSTOMER'] } });
    renderWithProviders(<BulkAddPage />);
    expect(await screen.findByText(/product staff only/i)).toBeInTheDocument();
  });

  it('downloads the template as a file', async () => {
    const user = userEvent.setup();
    api.bulkTemplate.mockResolvedValue(new Blob(['name,description'], { type: 'text/csv' }));
    const create = vi.fn(() => 'blob:template');
    const revoke = vi.fn();
    Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    renderWithProviders(<BulkAddPage />);
    await user.click(screen.getByTestId('bulk-template'));
    await waitFor(() => expect(click).toHaveBeenCalled());
    expect(create).toHaveBeenCalled();
    expect(revoke).toHaveBeenCalledWith('blob:template');
    click.mockRestore();
  });

  it('refuses a file that is not a CSV or is too large, before sending anything', async () => {
    renderWithProviders(<BulkAddPage />);
    choose(csv('products.xlsx'));
    expect(await screen.findByTestId('bulk-error')).toHaveTextContent('Please choose a CSV file');
    choose(csv('big.csv', 1024 * 1024 + 1));
    await waitFor(() => expect(screen.getByTestId('bulk-error')).toHaveTextContent('larger than 1 MB'));
    expect(screen.getByTestId('bulk-check')).toBeDisabled();
    expect(api.bulk).not.toHaveBeenCalled();
  });

  it('checks the file without adding anything, then adds the drafts when every row is good', async () => {
    const user = userEvent.setup();
    api.bulk.mockResolvedValueOnce(report()).mockResolvedValueOnce(report({ committed: true, created: 2, rows: report().rows.map((r) => ({ ...r, status: 'CREATED' as const, productId: 'p' })) }));
    renderWithProviders(<BulkAddPage />);
    expect(screen.getByTestId('bulk-check')).toBeDisabled();
    choose(csv());
    await user.click(screen.getByTestId('bulk-check'));
    expect(await screen.findByTestId('bulk-summary')).toHaveTextContent('All 2 rows look good. Nothing has been added yet.');
    expect(api.bulk).toHaveBeenCalledWith(expect.any(File), false);
    expect(screen.getAllByTestId('bulk-row')).toHaveLength(2);
    await user.click(screen.getByTestId('bulk-commit'));
    await waitFor(() => expect(api.bulk).toHaveBeenLastCalledWith(expect.any(File), true));
    expect(await screen.findByTestId('bulk-done')).toHaveTextContent('2 drafts added');
    expect(screen.queryByTestId('bulk-commit')).toBeNull();
    expect(within(screen.getAllByTestId('bulk-row')[0]).getByText('Added as a draft')).toBeInTheDocument();
  });

  it('shows every problem row by row and offers no way to add until the file is fixed', async () => {
    const user = userEvent.setup();
    api.bulk.mockResolvedValue(report({ okRows: 1, problemRows: 1, rows: [
      { row: 2, name: 'Bat', status: 'OK', problems: [], productId: null },
      { row: 3, name: '', status: 'PROBLEM', problems: ['name: this is required.', 'brand: "Nobody" is not in the catalogue.'], productId: null }] }));
    renderWithProviders(<BulkAddPage />);
    choose(csv());
    await user.click(screen.getByTestId('bulk-check'));
    expect(await screen.findByTestId('bulk-summary')).toHaveTextContent('1 row has a problem and 1 look good. Fix the file and check it again: nothing is added until every row is right.');
    const rows = screen.getAllByTestId('bulk-row');
    expect(rows[1]).toHaveAttribute('data-status', 'PROBLEM');
    expect(rows[1]).toHaveTextContent('(no name)');
    expect(rows[1]).toHaveTextContent('name: this is required.');
    expect(rows[1]).toHaveTextContent('brand: "Nobody" is not in the catalogue.');
    expect(screen.queryByTestId('bulk-commit')).toBeNull();
  });

  it('explains a file-level problem and shows no rows', async () => {
    const user = userEvent.setup();
    api.bulk.mockResolvedValue(report({ okRows: 0, rows: [], fileProblems: ['The first row must have a column called "selling_price". Download the template to see all columns.'] }));
    renderWithProviders(<BulkAddPage />);
    choose(csv());
    await user.click(screen.getByTestId('bulk-check'));
    expect(await screen.findByTestId('bulk-file-problems')).toHaveTextContent('"selling_price"');
    expect(screen.queryByTestId('bulk-row')).toBeNull();
    expect(screen.queryByTestId('bulk-commit')).toBeNull();
  });

  it('turns a server failure into a plain sentence', async () => {
    const user = userEvent.setup();
    api.bulk.mockRejectedValue(apiError(500, 'INTERNAL_ERROR', 'An unexpected error occurred'));
    renderWithProviders(<BulkAddPage />);
    choose(csv());
    await user.click(screen.getByTestId('bulk-check'));
    const error = await screen.findByTestId('bulk-error');
    expect(error).toHaveTextContent('The file could not be checked. Please try again.');
    expect(error).not.toHaveTextContent(/500|INTERNAL|unexpected/i);
  });
});
