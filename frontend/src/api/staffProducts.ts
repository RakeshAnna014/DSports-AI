import apiClient from '@/api/client';
import type { ProductDetail } from '@/types/catalog';

/** Staff product management (administrators and catalog managers). The server checks the role on every call. */
export interface StaffProductRow {
  id: string; sku: string; name: string; status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'; sport: string; brand: string; variantLabel: string | null;
  mrp: number | null; sellingPrice: number | null; availableQuantity: number | null; reorderLevel: number | null; lowStock: boolean;
  imageUrl: string | null; updatedAt: string;
}
export interface StaffProductPage { items: StaffProductRow[]; total: number; page: number; size: number }
export interface StaffProductQuery { search?: string; status?: string; sportId?: string; brandId?: string; lowStock?: boolean; page?: number; size?: number }

export interface DraftRequest {
  name: string; description?: string; brandId: string; categoryId: string; sportId: string; variantLabel?: string; sku?: string;
  mrp: number; sellingPrice: number; startingStock: number; reorderLevel?: number;
}
export interface PriceView { productId: string; mrp: number; sellingPrice: number; currency: string }
export interface Created { product: ProductDetail; price: PriceView; startingStock: number; warehouseId: string }
export interface VariantView { productId: string; label: string; sku: string; status: string; price: PriceView | null }
export interface VariantRequest { variantLabel: string; sku?: string; mrp: number; sellingPrice: number; startingStock: number; reorderLevel?: number }

export interface PhotoView {
  id: string; scope: 'FAMILY' | 'VARIANT'; altText: string | null; main: boolean; displayOrder: number; width: number; height: number;
  thumbUrl: string; cardUrl: string; fullUrl: string;
}
export interface Photos { shared: PhotoView[]; own: PhotoView[] }

export interface BulkRow { row: number; name: string; status: 'OK' | 'PROBLEM' | 'CREATED'; problems: string[]; productId: string | null }
export interface BulkReport { committed: boolean; created: number; okRows: number; problemRows: number; fileProblems: string[]; rows: BulkRow[] }

export interface AuditEntry { id: string; productId: string; actorId: string; action: string; changes: Record<string, { before: string | null; after: string | null }>; occurredAt: string }

const base = '/admin/catalog/products';

export const staffProductsApi = {
  overview: (params: StaffProductQuery) => apiClient.get<StaffProductPage>(`${base}/overview`, { params }).then((r) => r.data),
  get: (id: string) => apiClient.get<ProductDetail>(`${base}/${id}`).then((r) => r.data),
  update: (id: string, body: Record<string, unknown>) => apiClient.put<ProductDetail>(`${base}/${id}`, body).then((r) => r.data),
  createDraft: (body: DraftRequest) => apiClient.post<Created>(`${base}/draft`, body).then((r) => r.data),
  skuSuggestion: (name: string, variantLabel?: string) => apiClient.get<{ sku: string }>(`${base}/sku-suggestion`, { params: { name, variantLabel } }).then((r) => r.data.sku),
  price: (id: string) => apiClient.get<PriceView>(`${base}/${id}/price`).then((r) => r.data),
  changePrice: (id: string, mrp: number, sellingPrice: number) => apiClient.put<PriceView>(`${base}/${id}/price`, { mrp, sellingPrice }).then((r) => r.data),
  variants: (id: string) => apiClient.get<VariantView[]>(`${base}/${id}/variants`).then((r) => r.data),
  addVariant: (id: string, body: VariantRequest) => apiClient.post<Created>(`${base}/${id}/variants`, body).then((r) => r.data),
  duplicate: (id: string) => apiClient.post<Created>(`${base}/${id}/duplicate`).then((r) => r.data),
  tags: (id: string) => apiClient.get<{ tags: string[] }>(`${base}/${id}/tags`).then((r) => r.data.tags),
  replaceTags: (id: string, tags: string[]) => apiClient.put<{ tags: string[] }>(`${base}/${id}/tags`, { tags }).then((r) => r.data.tags),
  publish: (id: string) => apiClient.patch<ProductDetail>(`${base}/${id}/publish`).then((r) => r.data),
  archive: (id: string) => apiClient.patch<ProductDetail>(`${base}/${id}/archive`).then((r) => r.data),
  history: (id: string, limit = 50) => apiClient.get<AuditEntry[]>(`${base}/${id}/history`, { params: { limit } }).then((r) => r.data),

  bulkTemplate: () => apiClient.get<Blob>(`${base}/bulk/template`, { responseType: 'blob' }).then((r) => r.data),
  /** commit=false only checks the file and reports every row; commit=true creates the drafts when the file has no problems. */
  bulk: (file: File, commit: boolean) => {
    const form = new FormData();
    form.append('file', file, file.name);
    return apiClient.post<BulkReport>(`${base}/bulk`, form, { params: { commit }, headers: { 'Content-Type': 'multipart/form-data' } }).then((r) => r.data);
  },

  photos: (id: string) => apiClient.get<Photos>(`${base}/${id}/media`).then((r) => r.data),
  uploadPhoto: (id: string, file: File, scope: 'FAMILY' | 'VARIANT', altText?: string) => {
    const form = new FormData();
    form.append('file', file, file.name);
    if (altText) form.append('alt', altText);
    // The shared client sends JSON by default, which would turn the form into JSON: say multipart so the file goes as a file (the browser adds the boundary).
    return apiClient.post<PhotoView>(`${base}/${id}/media`, form, { params: { scope }, headers: { 'Content-Type': 'multipart/form-data' } }).then((r) => r.data);
  },
  updatePhoto: (id: string, photoId: string, body: { altText?: string; main?: boolean }) => apiClient.patch<PhotoView>(`${base}/${id}/media/${photoId}`, body).then((r) => r.data),
  orderPhotos: (id: string, scope: 'FAMILY' | 'VARIANT', ids: string[]) => apiClient.put<PhotoView[]>(`${base}/${id}/media/order`, { ids }, { params: { scope } }).then((r) => r.data),
  removePhoto: (id: string, photoId: string) => apiClient.delete<void>(`${base}/${id}/media/${photoId}`).then(() => undefined),
};

export const isCatalogStaff = (roles?: string[]) => !!roles?.some((r) => ['ADMIN', 'ROLE_ADMIN', 'CATALOG_MANAGER', 'ROLE_CATALOG_MANAGER'].includes(r));
