import { getApiError } from '@/api/errors';

/** What staff see when a save fails: plain words, never a field path, status code or stack. The server's own message is shown only when it was written for people. */
const BY_CODE: Record<string, string> = {
  DUPLICATE_SKU: 'Another product already uses that SKU. Leave the SKU blank to have one made for you.',
  DUPLICATE_SLUG: 'Another product already has that name in the shop address. Please change the name a little.',
  OPTIMISTIC_LOCKING_CONFLICT: 'Someone else changed this product while you were editing. Please reload the page and try again.',
  ARCHIVED_ENTITY: 'This product is archived, so it can no longer be changed.',
  PRODUCT_NOT_FOUND: 'We could not find that product. It may have been removed.',
};

export const friendlyError = (err: unknown, fallback: string): string => {
  const api = getApiError(err);
  if (!api) return fallback;
  if (BY_CODE[api.code]) return BY_CODE[api.code];
  if (api.status === 403) return 'You do not have permission to do that.';
  if (api.status === 401) return 'Your session has ended. Please sign in again.';
  if (api.status === 429) return api.message;
  if (api.status >= 500) return fallback;
  if (api.validationErrors?.length) return 'Please check the highlighted fields and try again.';
  return api.message || fallback;
};
