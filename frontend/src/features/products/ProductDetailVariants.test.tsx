import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { renderWithProviders } from '@/test/render';
import ProductDetailPage from './ProductDetailPage';

const navigate = vi.fn();
vi.mock('react-router-dom', async (orig) => ({ ...(await orig<typeof import('react-router-dom')>()), useNavigate: () => navigate }));

const variants = vi.fn();
const query = (data: unknown) => ({ data, isLoading: false, isError: false });
vi.mock('@/hooks/useCatalog', () => ({
  useProductDetail: (id: string) => query({ id, sku: 'BAT-5', name: 'Willow Bat', description: '', brandId: 'b', categoryId: 'c', sportId: 's', status: 'ACTIVE', images: [] }),
  useProductAttributes: () => query({}),
  useProductVariants: (id: string) => query(variants(id)),
  useProducts: () => query([]),
  usePrices: () => query([{ id: 'x', mrp: 1500, sellingPrice: 1299, currency: 'INR' }]),
  useInventory: () => query([{ productId: 'p-5', availableQuantity: 10, status: 'IN_STOCK' }]),
  useBrands: () => query([{ id: 'b', name: 'SG' }]),
  useCategories: () => query([{ id: 'c', name: 'Bat' }]),
}));
vi.mock('@/components/ImageGallery', () => ({ default: () => <div /> }));
vi.mock('@/features/ai/AiCommerceSearch', () => ({ default: () => <div /> }));
vi.mock('@/features/reviews/ProductReviewsSection', () => ({ default: () => <div /> }));
vi.mock('@/components/products/ScenarioRecommendations', () => ({ default: () => <div /> }));
vi.mock('@/components/ProductCard', () => ({ default: () => <div /> }));

const renderPage = (id: string) => renderWithProviders(<Routes><Route path="/products/:id" element={<ProductDetailPage />} /></Routes>, `/products/${id}`);

describe('the product page version selector', () => {
  beforeEach(() => vi.clearAllMocks());

  it('shows nothing for a product with a single version', () => {
    variants.mockReturnValue([{ productId: 'p-5', label: 'Size 5', sku: 'BAT-5' }]);
    renderPage('p-5');
    expect(screen.queryByTestId('variant-selector')).toBeNull();
  });

  it('offers every published size, marks the current one, and opens another when it is chosen', async () => {
    const user = userEvent.setup();
    variants.mockReturnValue([{ productId: 'p-5', label: 'Size 5', sku: 'BAT-5' }, { productId: 'p-6', label: 'Size 6', sku: 'BAT-6' }]);
    renderPage('p-5');
    const options = await screen.findAllByTestId('variant-option');
    expect(options.map((o) => o.textContent)).toEqual(['Size 5', 'Size 6']);
    expect(options[0]).toHaveAttribute('aria-pressed', 'true');
    expect(options[1]).toHaveAttribute('aria-pressed', 'false');
    await user.click(options[0]);
    expect(navigate).not.toHaveBeenCalled();
    await user.click(options[1]);
    expect(navigate).toHaveBeenCalledWith('/products/p-6');
  });
});
