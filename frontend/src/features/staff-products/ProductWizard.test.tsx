import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import { pick, renderWithProviders } from '@/test/render';
import { apiError } from '@/test/venueFixtures';
import ProductWizardPage from './ProductWizardPage';
import { reordered } from './PhotosStep';
import { staffProductsApi, type PhotoView } from '@/api/staffProducts';
import { catalogApi } from '@/api/catalog';
import { useAuthStore } from '@/store/authStore';

const navigate = vi.fn();
vi.mock('react-router-dom', async (orig) => ({ ...(await orig<typeof import('react-router-dom')>()), useNavigate: () => navigate }));
vi.mock('@/api/staffProducts', async (orig) => {
  const real = await orig<typeof import('@/api/staffProducts')>();
  const names = ['get', 'update', 'createDraft', 'price', 'changePrice', 'variants', 'addVariant', 'tags', 'replaceTags', 'publish', 'archive', 'photos', 'uploadPhoto', 'updatePhoto', 'orderPhotos', 'removePhoto'];
  return { ...real, staffProductsApi: Object.fromEntries(names.map((n) => [n, vi.fn()])) };
});
vi.mock('@/api/catalog', () => ({ catalogApi: { getSports: vi.fn(), getCategories: vi.fn(), getBrands: vi.fn() } }));
vi.mock('@/components/ImageGallery', () => ({ default: ({ images }: { images?: { url: string }[] }) => <div data-testid="gallery">{images?.map((i) => i.url).join(',')}</div> }));
const api = vi.mocked(staffProductsApi);
const catalog = vi.mocked(catalogApi);

const product = (over: Record<string, unknown> = {}) => ({
  id: 'p-1', sku: 'BAT-1', name: 'Willow Bat', slug: 'willow-bat', description: 'Light and balanced', brandId: 'b-1', categoryId: 'c-1', sportId: 's-1',
  weight: null, weightUnit: null, length: null, width: null, height: null, dimensionUnit: null, status: 'DRAFT', images: [], createdAt: '', updatedAt: '', ...over,
}) as never;
const photo = (id: string, over: Partial<PhotoView> = {}): PhotoView => ({
  id, scope: 'FAMILY', altText: null, main: false, displayOrder: 0, width: 800, height: 600, thumbUrl: `/api/media/${id}/thumb`, cardUrl: `/api/media/${id}/card`, fullUrl: `/api/media/${id}/full`, ...over,
});
const jpeg = (name = 'bat.jpg') => new File([new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 0])], name, { type: 'image/jpeg' });

const renderWizard = (route: string) => renderWithProviders(
  <Routes><Route path="/staff/products/new" element={<ProductWizardPage />} /><Route path="/staff/products/:id/edit" element={<ProductWizardPage />} /></Routes>, route);

beforeEach(() => {
  vi.clearAllMocks();
  useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-1', email: 'a@b.c', roles: ['CUSTOMER', 'CATALOG_MANAGER'] } });
  catalog.getSports.mockResolvedValue([{ id: 's-1', name: 'Cricket' }] as never);
  catalog.getCategories.mockResolvedValue([{ id: 'c-1', name: 'Bat' }] as never);
  catalog.getBrands.mockResolvedValue([{ id: 'b-1', name: 'SG' }] as never);
  api.get.mockResolvedValue(product());
  api.price.mockResolvedValue({ productId: 'p-1', mrp: 1500, sellingPrice: 1299, currency: 'INR' });
  api.tags.mockResolvedValue(['junior']);
  api.variants.mockResolvedValue([{ productId: 'p-1', label: 'Size 5', sku: 'BAT-1', status: 'DRAFT', price: { productId: 'p-1', mrp: 1500, sellingPrice: 1299, currency: 'INR' } }]);
  api.photos.mockResolvedValue({ shared: [], own: [] });
});

describe('the product wizard', () => {
  it('is for product staff only', async () => {
    useAuthStore.setState({ isAuthenticated: true, user: { userId: 'u-2', email: 'c@b.c', roles: ['CUSTOMER'] } });
    renderWizard('/staff/products/new');
    expect(await screen.findByText(/product staff only/i)).toBeInTheDocument();
  });

  it('only opens the first step until the draft exists', async () => {
    renderWizard('/staff/products/new');
    expect(await screen.findByTestId('basics-step')).toBeInTheDocument();
    expect(within(screen.getByTestId('wizard-steps')).getByRole('button', { name: /photos/i })).toBeDisabled();
  });

  it('asks in plain words for what is missing before it saves anything', async () => {
    const user = userEvent.setup();
    renderWizard('/staff/products/new');
    await user.click(await screen.findByTestId('save-basics'));
    expect(await screen.findByText('Give the product a name.')).toBeInTheDocument();
    expect(screen.getByText('Choose a sport.')).toBeInTheDocument();
    expect(screen.getByText('Enter the selling price (more than zero).')).toBeInTheDocument();
    expect(api.createDraft).not.toHaveBeenCalled();
  });

  it('refuses an MRP below the price', async () => {
    const user = userEvent.setup();
    renderWizard('/staff/products/new');
    await user.type(await screen.findByLabelText(/selling price/i), '1299');
    await user.type(screen.getByLabelText(/^MRP/i), '1000');
    await user.click(screen.getByTestId('save-basics'));
    expect(await screen.findByText('The MRP cannot be lower than the selling price.')).toBeInTheDocument();
    expect(api.createDraft).not.toHaveBeenCalled();
  });

  it('saves a draft with its price and stock and moves on to the next step', async () => {
    const user = userEvent.setup();
    api.createDraft.mockResolvedValue({ product: product({ id: 'p-9' }), price: {} as never, startingStock: 12, warehouseId: 'w' });
    api.replaceTags.mockResolvedValue(['left hand']);
    renderWizard('/staff/products/new');
    await user.type(await screen.findByLabelText(/product name/i), 'Kashmir Willow Bat');
    await pick(user, /sport/i, 'Cricket');
    await pick(user, /category/i, 'Bat');
    await pick(user, /brand/i, 'SG');
    await user.type(screen.getByLabelText(/selling price/i), '1299');
    await user.type(screen.getByLabelText(/^MRP/i), '1500');
    await user.clear(screen.getByLabelText(/how many do you have/i));
    await user.type(screen.getByLabelText(/how many do you have/i), '12');
    await user.type(screen.getByLabelText(/size, weight or colour/i), 'Size 5');
    await user.type(screen.getByLabelText(/search words/i), 'left hand');
    await user.click(screen.getByTestId('save-basics'));
    await waitFor(() => expect(api.createDraft).toHaveBeenCalledWith(expect.objectContaining({
      name: 'Kashmir Willow Bat', sportId: 's-1', categoryId: 'c-1', brandId: 'b-1', mrp: 1500, sellingPrice: 1299, startingStock: 12, variantLabel: 'Size 5' })));
    expect(api.replaceTags).toHaveBeenCalledWith('p-9', ['left hand']);
    expect(navigate).toHaveBeenCalledWith('/staff/products/p-9/edit?step=1');
  });

  it('turns a server refusal into a friendly sentence, never a code', async () => {
    const user = userEvent.setup();
    api.createDraft.mockRejectedValue(apiError(409, 'DUPLICATE_SKU', 'Product with SKU X already exists'));
    renderWizard('/staff/products/new');
    await user.type(await screen.findByLabelText(/product name/i), 'Bat');
    await pick(user, /sport/i, 'Cricket');
    await pick(user, /category/i, 'Bat');
    await pick(user, /brand/i, 'SG');
    await user.type(screen.getByLabelText(/selling price/i), '100');
    await user.type(screen.getByLabelText(/^MRP/i), '120');
    await user.click(screen.getByTestId('save-basics'));
    const error = await screen.findByTestId('basics-error');
    expect(error).toHaveTextContent('Another product already uses that SKU');
    expect(error).not.toHaveTextContent(/DUPLICATE|409|exception/i);
  });

  it('edits an existing product: shows its values, keeps stock read-only, saves only what changed', async () => {
    const user = userEvent.setup();
    api.update.mockResolvedValue(product());
    api.changePrice.mockResolvedValue({ productId: 'p-1', mrp: 1500, sellingPrice: 1199, currency: 'INR' });
    renderWizard('/staff/products/p-1/edit');
    expect(await screen.findByDisplayValue('Willow Bat')).toBeInTheDocument();
    expect(screen.getByDisplayValue('1299')).toBeInTheDocument();
    expect(screen.getByLabelText(/starting stock/i)).toBeDisabled();
    expect(screen.getByText(/stock is changed by an administrator/i)).toBeInTheDocument();
    await user.clear(screen.getByLabelText(/selling price/i));
    await user.type(screen.getByLabelText(/selling price/i), '1199');
    await user.click(screen.getByTestId('save-basics'));
    await waitFor(() => expect(api.changePrice).toHaveBeenCalledWith('p-1', 1500, 1199));
    expect(api.update).toHaveBeenCalledWith('p-1', expect.objectContaining({ name: 'Willow Bat', slug: 'willow-bat' }));
    expect(api.replaceTags).not.toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith('/staff/products/p-1/edit?step=1');
  });
});

describe('starting from an approved sourcing proposal', () => {
  const fromSourcing = (sourcing: unknown) => render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={[{ pathname: '/staff/products/new', state: { sourcing } }]}>
        <Routes><Route path="/staff/products/new" element={<ProductWizardPage />} /></Routes>
      </MemoryRouter>
    </QueryClientProvider>);
  const SOURCING = { opportunityId: 'o-1', name: 'Victor Thruster K 12', brand: 'SG', sport: 'Cricket', category: 'Bat', model: 'TK-12', description: 'Attacking bat', specifications: { Weight: '1.2 kg' }, price: 4999, image_url: 'https://supplier.example/x.jpg' };

  it('fills in the facts once, says where they came from, and leaves price, stock and photos to the person', async () => {
    fromSourcing(SOURCING);
    expect(await screen.findByTestId('sourcing-banner')).toHaveTextContent('approved sourcing proposal for "Victor Thruster K 12"');
    expect(screen.getByTestId('sourcing-banner')).toHaveTextContent('no price, stock, photos or supplier details');
    await waitFor(() => expect(screen.getByLabelText(/product name/i)).toHaveValue('Victor Thruster K 12'));
    const description = (screen.getByLabelText(/^Description/i) as HTMLTextAreaElement).value;
    expect(description.split(/\r?\n/).filter(Boolean)).toEqual(['Attacking bat', 'Model: TK-12', 'Specifications', 'Weight: 1.2 kg']);
    expect(screen.getByLabelText(/selling price/i)).toHaveValue('');
    expect(screen.getByLabelText(/^MRP/i)).toHaveValue('');
    expect(screen.getByLabelText(/how many do you have/i)).toHaveValue('0');
    expect(screen.queryByText(/supplier\.example/)).toBeNull();
  });

  it('says what could not be matched, such as a brand the catalogue does not have', async () => {
    fromSourcing({ ...SOURCING, brand: 'Unknown Co' });
    await screen.findByTestId('sourcing-banner');
    await waitFor(() => expect(screen.getByTestId('sourcing-banner')).toHaveTextContent('"Unknown Co" is not in the catalogue yet'));
  });

  it('saves a draft from the prefilled facts only after the person adds the price and stock', async () => {
    const user = userEvent.setup();
    api.createDraft.mockResolvedValue({ product: product({ id: 'p-7' }), price: {} as never, startingStock: 4, warehouseId: 'w' });
    fromSourcing(SOURCING);
    await waitFor(() => expect(screen.getByLabelText(/product name/i)).toHaveValue('Victor Thruster K 12'));
    await user.click(screen.getByTestId('save-basics'));
    expect(await screen.findByText('Enter the selling price (more than zero).')).toBeInTheDocument();
    expect(api.createDraft).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText(/selling price/i), '4499');
    await user.type(screen.getByLabelText(/^MRP/i), '4999');
    await user.clear(screen.getByLabelText(/how many do you have/i));
    await user.type(screen.getByLabelText(/how many do you have/i), '4');
    await user.click(screen.getByTestId('save-basics'));
    await waitFor(() => expect(api.createDraft).toHaveBeenCalledWith(expect.objectContaining({ name: 'Victor Thruster K 12', sportId: 's-1', categoryId: 'c-1', brandId: 'b-1', mrp: 4999, sellingPrice: 4499, startingStock: 4 })));
  });

  it('ignores a malformed hand-over and shows an ordinary blank form', async () => {
    fromSourcing({ name: 'No id' });
    expect(await screen.findByTestId('basics-step')).toBeInTheDocument();
    expect(screen.queryByTestId('sourcing-banner')).toBeNull();
  });
});

describe('the sizes step', () => {
  it('adds another size and says it is saved as a draft', async () => {
    const user = userEvent.setup();
    api.addVariant.mockResolvedValue({ product: product({ id: 'p-2' }), price: {} as never, startingStock: 3, warehouseId: 'w' });
    renderWizard('/staff/products/p-1/edit?step=1');
    expect(await screen.findByTestId('no-variants')).toBeInTheDocument();
    await user.click(screen.getByTestId('add-variant'));
    expect(await screen.findByTestId('variant-problem')).toHaveTextContent('Say which size, weight or colour this one is.');
    await user.type(screen.getByLabelText(/size, weight or colour/i), 'Size 6');
    await user.type(screen.getByLabelText(/selling price/i), '1399');
    await user.type(screen.getByLabelText(/^MRP/i), '1600');
    await user.clear(screen.getByLabelText(/how many do you have/i));
    await user.type(screen.getByLabelText(/how many do you have/i), '3');
    await user.click(screen.getByTestId('add-variant'));
    await waitFor(() => expect(api.addVariant).toHaveBeenCalledWith('p-1', { variantLabel: 'Size 6', mrp: 1600, sellingPrice: 1399, startingStock: 3 }));
    expect(await screen.findByTestId('variant-added')).toHaveTextContent('saved as a draft');
  });
});

describe('the photos step', () => {
  const choose = (files: File[]) => fireEvent.change(screen.getByTestId('photo-input'), { target: { files } });

  it('uploads a chosen photo as shared by every size', async () => {
    api.uploadPhoto.mockResolvedValue(photo('m-1'));
    renderWizard('/staff/products/p-1/edit?step=2');
    await screen.findByTestId('no-photos');
    choose([jpeg()]);
    await waitFor(() => expect(api.uploadPhoto).toHaveBeenCalledTimes(1));
    expect(api.uploadPhoto).toHaveBeenCalledWith('p-1', expect.any(File), 'FAMILY');
    expect(await screen.findByTestId('upload-list')).toHaveTextContent('bat.jpg: Added.');
  });

  it('refuses a drawing (SVG) and a non-photo in plain words and uploads nothing', async () => {
    renderWizard('/staff/products/p-1/edit?step=2');
    await screen.findByTestId('no-photos');
    choose([new File(['<svg xmlns="http://www.w3.org/2000/svg"></svg>'], 'logo.svg'), new File(['MZ.....'], 'tool.exe')]);
    const list = await screen.findByTestId('upload-list');
    await waitFor(() => expect(list).toHaveTextContent(/SVG/));
    await waitFor(() => expect(list).toHaveTextContent(/not a photo we can use/));
    expect(api.uploadPhoto).not.toHaveBeenCalled();
  });

  it('says plainly when the browser cannot convert a WebP or HEIC photo', async () => {
    renderWizard('/staff/products/p-1/edit?step=2');
    await screen.findByTestId('no-photos');
    const heic = new Uint8Array([0, 0, 0, 24, ...Array.from('ftypheic').map((c) => c.charCodeAt(0)), 0, 0, 0, 0]);
    choose([new File([heic], 'IMG_0001.heic')]);
    const list = await screen.findByTestId('upload-list');
    await waitFor(() => expect(list).toHaveTextContent(/cannot open "IMG_0001.heic".*JPEG or PNG/));
    expect(api.uploadPhoto).not.toHaveBeenCalled();
  });

  it('shows a server refusal as a sentence', async () => {
    api.uploadPhoto.mockRejectedValue(apiError(400, 'VALIDATION_ERROR', 'That photo is too large (more than 6000 pixels on a side). Please use a smaller one.'));
    renderWizard('/staff/products/p-1/edit?step=2');
    await screen.findByTestId('no-photos');
    choose([jpeg()]);
    await waitFor(() => expect(screen.getByTestId('upload-list')).toHaveTextContent('too large (more than 6000 pixels'));
  });

  it('adds only what fits when a product would pass eight photos', async () => {
    api.photos.mockResolvedValue({ shared: Array.from({ length: 7 }, (_, i) => photo(`m-${i}`, { displayOrder: i, main: i === 0 })), own: [] });
    api.uploadPhoto.mockResolvedValue(photo('new'));
    renderWizard('/staff/products/p-1/edit?step=2');
    await waitFor(() => expect(screen.getAllByTestId('photo-card')).toHaveLength(7));
    choose([jpeg('a.jpg'), jpeg('b.jpg'), jpeg('c.jpg')]);
    expect(await screen.findByTestId('photos-error')).toHaveTextContent('at most 8 photos. Only the first 1 will be added.');
    await waitFor(() => expect(api.uploadPhoto).toHaveBeenCalledTimes(1));
  });

  it('changes the main photo, the order and the description, and removes a photo after asking', async () => {
    const user = userEvent.setup();
    api.photos.mockResolvedValue({ shared: [photo('m-1', { main: true, displayOrder: 0 }), photo('m-2', { displayOrder: 1, altText: 'Side' })], own: [] });
    api.updatePhoto.mockResolvedValue(photo('m-2'));
    api.orderPhotos.mockResolvedValue([]);
    api.removePhoto.mockResolvedValue(undefined);
    renderWizard('/staff/products/p-1/edit?step=2');
    const cards = await screen.findAllByTestId('photo-card');
    expect(within(cards[0]).getByTestId('main-badge')).toBeInTheDocument();
    await user.click(within(cards[1]).getByTestId('make-main'));
    await waitFor(() => expect(api.updatePhoto).toHaveBeenCalledWith('p-1', 'm-2', { main: true }));
    await user.click(within(cards[0]).getByRole('button', { name: /move photo 1 later/i }));
    await waitFor(() => expect(api.orderPhotos).toHaveBeenCalledWith('p-1', 'FAMILY', ['m-2', 'm-1']));
    const alt = within(cards[1]).getByLabelText(/describe this photo/i);
    await user.clear(alt);
    await user.type(alt, 'Back of the bat');
    await user.tab();
    await waitFor(() => expect(api.updatePhoto).toHaveBeenCalledWith('p-1', 'm-2', { altText: 'Back of the bat' }));
    await user.click(within(cards[1]).getByTestId('remove-photo'));
    expect(api.removePhoto).not.toHaveBeenCalled();
    await user.click(await screen.findByTestId('confirm-remove-photo'));
    await waitFor(() => expect(api.removePhoto).toHaveBeenCalledWith('p-1', 'm-2'));
  });

  it('lets a size have its own photos, shown apart from the shared ones', async () => {
    const user = userEvent.setup();
    api.variants.mockResolvedValue([
      { productId: 'p-1', label: 'Size 5', sku: 'A', status: 'DRAFT', price: null }, { productId: 'p-2', label: 'Size 6', sku: 'B', status: 'DRAFT', price: null }]);
    api.photos.mockResolvedValue({ shared: [photo('shared-1', { main: true })], own: [photo('own-1', { scope: 'VARIANT', main: true })] });
    api.uploadPhoto.mockResolvedValue(photo('own-2', { scope: 'VARIANT' }));
    renderWizard('/staff/products/p-1/edit?step=2');
    expect(await screen.findByText(/this version has its own photos/i)).toBeInTheDocument();
    expect(within(screen.getAllByTestId('photo-card')[0]).getByRole('img')).toHaveAttribute('src', '/api/media/shared-1/card');
    await user.click(screen.getByRole('radio', { name: /only "size 5"/i }));
    await waitFor(() => expect(within(screen.getAllByTestId('photo-card')[0]).getByRole('img')).toHaveAttribute('src', '/api/media/own-1/card'));
    choose([jpeg()]);
    await waitFor(() => expect(api.uploadPhoto).toHaveBeenCalledWith('p-1', expect.any(File), 'VARIANT'));
  });

  it('reordered moves a photo to the place of another', () => {
    expect(reordered(['a', 'b', 'c', 'd'], 'd', 'b')).toEqual(['a', 'd', 'b', 'c']);
    expect(reordered(['a', 'b', 'c'], 'a', 'c')).toEqual(['b', 'a', 'c']);
    expect(reordered(['a', 'b'], 'a', 'a')).toEqual(['a', 'b']);
  });
});

describe('the preview and publish step', () => {
  it('shows the product as customers see it and publishes only after confirmation', async () => {
    const user = userEvent.setup();
    api.get.mockResolvedValue(product({ images: [{ id: 'i-1', url: '/api/media/m-1/full', displayOrder: 0, primary: true }] }));
    api.publish.mockResolvedValue(product({ status: 'ACTIVE' }));
    renderWizard('/staff/products/p-1/edit?step=3');
    const preview = await screen.findByTestId('customer-preview');
    expect(preview).toHaveTextContent('Willow Bat');
    expect(preview).toHaveTextContent('₹1,299');
    expect(screen.getByTestId('gallery')).toHaveTextContent('/api/media/m-1/full');
    expect(screen.getByTestId('readiness')).toHaveTextContent('It has 1 photo');
    expect(screen.getByTestId('status-chip')).toHaveTextContent('Draft');
    await user.click(screen.getByTestId('publish'));
    expect(api.publish).not.toHaveBeenCalled();
    await user.click(await screen.findByTestId('confirm-status-change'));
    await waitFor(() => expect(api.publish).toHaveBeenCalledWith('p-1'));
    expect(await screen.findByTestId('publish-message')).toHaveTextContent('Published. Customers can now see it');
  });

  it('will not publish without a price, and warns about missing photos', async () => {
    api.price.mockRejectedValue(apiError(404, 'NOT_FOUND', 'no price'));
    renderWizard('/staff/products/p-1/edit?step=3');
    await screen.findByTestId('customer-preview');
    await waitFor(() => expect(screen.getByTestId('publish')).toBeDisabled());
    expect(screen.getByTestId('readiness')).toHaveTextContent('no price yet');
    expect(screen.getByTestId('readiness')).toHaveTextContent('no photos');
  });

  it('offers the shop link and archiving for a published product, and nothing for an archived one', async () => {
    api.get.mockResolvedValue(product({ status: 'ACTIVE' }));
    const view = renderWizard('/staff/products/p-1/edit?step=3');
    expect(await screen.findByTestId('view-in-shop')).toHaveAttribute('href', '/products/p-1');
    expect(screen.getByTestId('archive')).toBeInTheDocument();
    view.unmount();
    api.get.mockResolvedValue(product({ status: 'ARCHIVED' }));
    renderWizard('/staff/products/p-1/edit?step=3');
    expect(await screen.findByText(/this product is archived/i)).toBeInTheDocument();
    expect(screen.queryByTestId('publish')).toBeNull();
  });
});
