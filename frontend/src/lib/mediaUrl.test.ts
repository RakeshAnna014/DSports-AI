import { describe, expect, it } from 'vitest';
import { mediaUrl } from './mediaUrl';

const ID = '3f2b8f0e-6c1a-4d57-9a43-0d5a1b7c9e11';

describe('mediaUrl', () => {
  it('asks an uploaded photo for the size the screen needs', () => {
    expect(mediaUrl(`/api/media/${ID}/full`, 'card')).toBe(`/api/media/${ID}/card`);
    expect(mediaUrl(`/api/media/${ID}/card`, 'thumb')).toBe(`/api/media/${ID}/thumb`);
    expect(mediaUrl(`/api/media/${ID}`, 'full')).toBe(`/api/media/${ID}/full`);
  });
  it('leaves every other address alone', () => {
    for (const url of ['/products/cricket/bat-1.svg', 'https://example.com/a.jpg', `/api/media/${ID}/original`, '/api/media/not-an-id/full', '']) {
      expect(mediaUrl(url, 'card')).toBe(url);
    }
    expect(mediaUrl(undefined, 'card')).toBeUndefined();
    expect(mediaUrl(null, 'card')).toBeNull();
  });
});
