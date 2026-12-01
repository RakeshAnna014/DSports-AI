/**
 * Gets a chosen file ready for upload, in the browser, before anything is sent.
 * The server only accepts JPEG and PNG, so a WebP, HEIC, AVIF, GIF or BMP photo (what phones and websites often produce) is converted to JPEG here.
 * The type is decided from the first bytes of the file, never from its name. When a photo cannot be converted the person gets a plain-language
 * reason and what to do next; nothing technical is shown.
 */
export const MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
const MAX_EDGE = 4000;

export type Prepared = { ok: true; file: File; converted: boolean } | { ok: false; message: string };
export type Kind = 'jpeg' | 'png' | 'convertible' | 'svg' | 'unknown';

export interface Decoder {
  /** Opens the file as a picture (rejects when the browser cannot open it). */
  decode(file: File): Promise<{ width: number; height: number; draw(canvasWidth: number, canvasHeight: number): Promise<Blob | null> }>;
}

export const sniff = (bytes: Uint8Array, name = ''): Kind => {
  const at = (i: number) => bytes[i] ?? 0;
  const text = (from: number, to: number) => String.fromCharCode(...Array.from(bytes.slice(from, to)));
  if (at(0) === 0xff && at(1) === 0xd8 && at(2) === 0xff) return 'jpeg';
  if (at(0) === 0x89 && text(1, 4) === 'PNG') return 'png';
  if (text(0, 4) === 'RIFF' && text(8, 12) === 'WEBP') return 'convertible';
  if (text(0, 3) === 'GIF') return 'convertible';
  if (text(0, 2) === 'BM') return 'convertible';
  if (text(4, 8) === 'ftyp' && /^(heic|heix|hevc|hevx|heim|heis|mif1|msf1|avif|avis)/.test(text(8, 12))) return 'convertible';
  const head = text(0, Math.min(bytes.length, 300)).trimStart().toLowerCase();
  if (head.startsWith('<svg') || (head.startsWith('<?xml') && head.includes('<svg')) || /\.svg$/i.test(name)) return 'svg';
  return 'unknown';
};

const browserDecoder: Decoder = {
  async decode(file) {
    const bitmap = await createImageBitmap(file);
    return {
      width: bitmap.width,
      height: bitmap.height,
      draw: (w, h) => {
        const canvas = document.createElement('canvas');
        canvas.width = w;
        canvas.height = h;
        const context = canvas.getContext('2d');
        if (!context) return Promise.resolve(null);
        context.fillStyle = '#ffffff';
        context.fillRect(0, 0, w, h);
        context.drawImage(bitmap, 0, 0, w, h);
        return new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.9));
      },
    };
  },
};

/** The first bytes of a file (FileReader works everywhere, including the test environment). */
const readHead = (file: File): Promise<Uint8Array> => new Promise((resolve, reject) => {
  const reader = new FileReader();
  reader.onload = () => resolve(new Uint8Array(reader.result as ArrayBuffer));
  reader.onerror = () => reject(reader.error);
  reader.readAsArrayBuffer(file.slice(0, 300));
});

const jpegName = (name: string) => `${name.replace(/\.[^.]+$/, '') || 'photo'}.jpg`;
const mb = (bytes: number) => (bytes / 1024 / 1024).toFixed(1);

export const prepareImage = async (file: File, decoder: Decoder = browserDecoder): Promise<Prepared> => {
  if (file.size === 0) return { ok: false, message: `"${file.name}" is empty. Please choose another photo.` };
  const head = await readHead(file);
  const kind = sniff(head, file.name);
  if (kind === 'svg') return { ok: false, message: `"${file.name}" is a drawing (SVG), which cannot be used. Please choose a photo saved as JPEG or PNG.` };
  if (kind === 'unknown') return { ok: false, message: `"${file.name}" is not a photo we can use. Please choose a JPEG or PNG photo.` };
  if ((kind === 'jpeg' || kind === 'png') && file.size <= MAX_UPLOAD_BYTES) return { ok: true, file, converted: false };

  // WebP, HEIC and the like, or a JPEG/PNG that is over 5 MB: redraw it as a JPEG, shrinking it if it is very large.
  let picture;
  try {
    picture = await decoder.decode(file);
  } catch {
    return {
      ok: false,
      message: kind === 'convertible'
        ? `Your browser cannot open "${file.name}". Please save or export it as a JPEG or PNG photo (on a phone, share it as "Most compatible"), then try again.`
        : `"${file.name}" is ${mb(file.size)} MB, which is over the 5 MB limit, and it could not be made smaller here. Please choose a smaller photo.`,
    };
  }
  const scale = Math.min(1, MAX_EDGE / Math.max(picture.width, picture.height));
  let blob = await picture.draw(Math.max(1, Math.round(picture.width * scale)), Math.max(1, Math.round(picture.height * scale)));
  if (blob && blob.size > MAX_UPLOAD_BYTES) {
    blob = await picture.draw(Math.max(1, Math.round(picture.width * scale * 0.6)), Math.max(1, Math.round(picture.height * scale * 0.6)));
  }
  if (!blob) return { ok: false, message: `We could not convert "${file.name}". Please save it as a JPEG or PNG photo and try again.` };
  if (blob.size > MAX_UPLOAD_BYTES) return { ok: false, message: `"${file.name}" is still over 5 MB after shrinking it. Please choose a smaller photo.` };
  return { ok: true, file: new File([blob], jpegName(file.name), { type: 'image/jpeg' }), converted: true };
};
