import { describe, expect, it } from 'vitest';
import type { InternalAxiosRequestConfig } from 'axios';
import apiClient from '@/api/client';
import { staffProductsApi } from './staffProducts';

describe('staffProductsApi.uploadPhoto', () => {
  it('sends the photo as a multipart file, not as JSON (the shared client defaults to JSON)', async () => {
    let seen: InternalAxiosRequestConfig | undefined;
    const original = apiClient.defaults.adapter;
    apiClient.defaults.adapter = async (config) => {
      seen = config;
      return { data: { id: 'm-1' }, status: 201, statusText: 'Created', headers: {}, config };
    };
    try {
      await staffProductsApi.uploadPhoto('p-1', new File([new Uint8Array([0xff, 0xd8, 0xff])], 'bat.jpg', { type: 'image/jpeg' }), 'FAMILY', 'Front');
    } finally {
      apiClient.defaults.adapter = original;
    }
    expect(seen?.url).toBe('/admin/catalog/products/p-1/media');
    expect(seen?.params).toEqual({ scope: 'FAMILY' });
    expect(seen?.data).toBeInstanceOf(FormData);
    expect(String(seen?.headers.get('Content-Type'))).toContain('multipart/form-data');
    const form = seen?.data as FormData;
    expect((form.get('file') as File).name).toBe('bat.jpg');
    expect(form.get('alt')).toBe('Front');
  });
});
