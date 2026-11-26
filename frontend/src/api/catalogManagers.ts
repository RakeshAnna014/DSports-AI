import apiClient from '@/api/client';
import type { GroundOwner, GroundOwnerAudit } from '@/types/venues';

/** Administrators: who is a catalog manager (staff who manage products and nothing else). Same shapes as the ground-owner list. */
export const catalogManagersApi = {
  list: () => apiClient.get<GroundOwner[]>('/v1/admin/catalog-managers').then((r) => r.data),
  grant: (email: string) => apiClient.post<{ id: string; email: string; changed: boolean }>('/v1/admin/catalog-managers', { email }).then((r) => r.data),
  remove: (userId: string) => apiClient.delete<void>(`/v1/admin/catalog-managers/${userId}`).then(() => undefined),
  audit: () => apiClient.get<GroundOwnerAudit[]>('/v1/admin/catalog-managers/audit', { params: { limit: 50 } }).then((r) => r.data),
};

export const isCatalogManager = (roles?: string[]) => !!roles?.some((r) => r === 'CATALOG_MANAGER' || r === 'ROLE_CATALOG_MANAGER');
