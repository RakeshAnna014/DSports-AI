import { describe, expect, it, vi } from 'vitest';
import { MAX_UPLOAD_BYTES, prepareImage, sniff, type Decoder } from './prepareImage';

const file = (bytes: number[] | Uint8Array, name: string, size?: number) => {
  const data = new Uint8Array(size ?? bytes.length);
  data.set(bytes);
  return new File([data], name);
};
const ascii = (s: string) => Array.from(s).map((c) => c.charCodeAt(0));
const JPEG = [0xff, 0xd8, 0xff, 0xe0];
const PNG = [0x89, ...ascii('PNG'), 0x0d, 0x0a, 0x1a, 0x0a];
const WEBP = [...ascii('RIFF'), 0, 0, 0, 0, ...ascii('WEBP')];
const HEIC = [0, 0, 0, 24, ...ascii('ftypheic')];

const decoderOf = (width: number, height: number, blobSize = 1000): Decoder => ({
  decode: async () => ({ width, height, draw: vi.fn(async () => new Blob([new Uint8Array(blobSize)], { type: 'image/jpeg' })) }),
});
const failing: Decoder = { decode: async () => { throw new Error('cannot open'); } };

describe('sniff', () => {
  it('decides the type from the first bytes, never from the name', () => {
    expect(sniff(new Uint8Array(JPEG), 'photo.png')).toBe('jpeg');
    expect(sniff(new Uint8Array(PNG), 'photo.jpg')).toBe('png');
    expect(sniff(new Uint8Array(WEBP))).toBe('convertible');
    expect(sniff(new Uint8Array(HEIC))).toBe('convertible');
    expect(sniff(new Uint8Array(ascii('GIF89a')))).toBe('convertible');
    expect(sniff(new Uint8Array(ascii('<svg xmlns="http://www.w3.org/2000/svg"/>')))).toBe('svg');
    expect(sniff(new Uint8Array(ascii('<?xml version="1.0"?><svg/>')))).toBe('svg');
    expect(sniff(new Uint8Array(ascii('MZ not a photo')), 'virus.jpg')).toBe('unknown');
  });
});

describe('prepareImage', () => {
  it('passes a JPEG or PNG within 5 MB through untouched', async () => {
    for (const bytes of [JPEG, PNG]) {
      const original = file(bytes, 'bat.x');
      const result = await prepareImage(original, failing);
      expect(result).toEqual({ ok: true, file: original, converted: false });
    }
  });

  it('converts WebP and HEIC to a JPEG with a .jpg name', async () => {
    for (const [bytes, name] of [[WEBP, 'front.webp'], [HEIC, 'IMG_0001.HEIC']] as const) {
      const result = await prepareImage(file(bytes, name), decoderOf(3000, 2000));
      expect(result.ok).toBe(true);
      if (result.ok) {
        expect(result.converted).toBe(true);
        expect(result.file.type).toBe('image/jpeg');
        expect(result.file.name).toMatch(/\.jpg$/);
      }
    }
  });

  it('explains plainly when the browser cannot open a photo, naming what to do', async () => {
    const result = await prepareImage(file(HEIC, 'IMG_0002.heic'), failing);
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.message).toContain('IMG_0002.heic');
      expect(result.message).toMatch(/JPEG or PNG/);
      expect(result.message).not.toMatch(/exception|error|undefined|decode/i);
    }
  });

  it('refuses SVG drawings, unknown files and empty files with friendly words', async () => {
    const svg = await prepareImage(file(ascii('<svg xmlns="x"><script>alert(1)</script></svg>'), 'logo.jpg'), decoderOf(10, 10));
    const unknown = await prepareImage(file(ascii('MZ......'), 'tool.exe'), decoderOf(10, 10));
    const empty = await prepareImage(new File([], 'nothing.jpg'), decoderOf(10, 10));
    expect([svg.ok, unknown.ok, empty.ok]).toEqual([false, false, false]);
    if (!svg.ok) expect(svg.message).toMatch(/SVG/);
    if (!unknown.ok) expect(unknown.message).toMatch(/JPEG or PNG/);
    if (!empty.ok) expect(empty.message).toMatch(/empty/);
  });

  it('shrinks a JPEG that is over 5 MB, and says so when it still cannot fit', async () => {
    const big = file(JPEG, 'huge.jpg', MAX_UPLOAD_BYTES + 10);
    const fitted = await prepareImage(big, decoderOf(6000, 4000, 2_000_000));
    expect(fitted.ok && fitted.converted).toBe(true);
    const stuck = await prepareImage(big, decoderOf(6000, 4000, MAX_UPLOAD_BYTES + 5));
    expect(stuck.ok).toBe(false);
    if (!stuck.ok) expect(stuck.message).toMatch(/over 5 MB/);
    const cannotOpen = await prepareImage(big, failing);
    expect(cannotOpen.ok).toBe(false);
  });
});
