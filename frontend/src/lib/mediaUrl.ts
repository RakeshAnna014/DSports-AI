export type MediaSize = 'thumb' | 'card' | 'full';

const UPLOADED = /^(\/api\/media\/[0-9a-f-]{36})(?:\/(?:thumb|card|full))?$/;

/**
 * An uploaded product photo is stored in three sizes under one address (`/api/media/<id>/<size>`); a screen asks for the size it needs
 * (a small list card does not download the large picture). Any other address (the seeded demo pictures, a plain web address) is returned unchanged.
 */
export const mediaUrl = (url: string | null | undefined, size: MediaSize): string | null | undefined => {
  if (!url) return url;
  const match = UPLOADED.exec(url);
  return match ? `${match[1]}/${size}` : url;
};
