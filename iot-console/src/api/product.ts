import { http } from './request';
import type { ProductItem, ThingModel, TslVersionItem } from '@/types/iot';

export const productApi = {
  list: () => http.get<never, ProductItem[]>('/products'),
  create: (payload: {
    product_key: string;
    name: string;
    node_type: 'DIRECT' | 'GATEWAY' | 'SUB_DEVICE';
    description?: string;
    thing_model: ThingModel;
  }) => http.post<never, { ok: boolean; product_key: string }>('/products', payload),
  update: (
    productKey: string,
    payload: {
      name: string;
      node_type: 'DIRECT' | 'GATEWAY' | 'SUB_DEVICE';
      description?: string;
    }
  ) => http.put<never, { ok: boolean; product_key: string }>(`/products/${encodeURIComponent(productKey)}`, payload),
  updateThingModel: (productKey: string, thingModel: ThingModel) =>
    http.put<never, { ok: boolean; product_key: string }>(`/products/${encodeURIComponent(productKey)}/thing-model`, thingModel),
  listTslVersions: (productKey: string) =>
    http.get<never, TslVersionItem[]>(`/products/${encodeURIComponent(productKey)}/thing-model/versions`),
  publishTslVersion: (
    productKey: string,
    payload: { version: string; release_notes?: string; thing_model: ThingModel }
  ) =>
    http.post<never, { ok: boolean; product_key: string; version: string }>(
      `/products/${encodeURIComponent(productKey)}/thing-model/versions`,
      payload
    ),
  rollbackTslVersion: (productKey: string, version: string) =>
    http.post<never, { ok: boolean; product_key: string; version: string }>(
      `/products/${encodeURIComponent(productKey)}/thing-model/versions/${encodeURIComponent(version)}/rollback`
    ),
  updateTslVersionStatus: (productKey: string, version: string, status: 'ACTIVE' | 'DEPRECATED') =>
    http.put<never, { ok: boolean; product_key: string; version: string }>(
      `/products/${encodeURIComponent(productKey)}/thing-model/versions/${encodeURIComponent(version)}/status`,
      { status }
    )
};
