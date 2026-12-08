import { http } from './request';
import type { BatchRegisterResponse, DeviceItem, PageResult } from '@/types/iot';

export interface DeviceQueryParams {
  productKey?: string;
  keyword?: string;
  online?: boolean;
  page?: number;
  pageSize?: number;
}

export const deviceApi = {
  listPage: (params?: DeviceQueryParams) =>
    http.get<never, PageResult<DeviceItem>>('/devices', { params }),

  listGateways: () => http.get<never, DeviceItem[]>('/gateways'),

  register: (payload: {
    product_key: string;
    device_key: string;
    project_id: string;
    parent_device_id?: string | null;
    name?: string;
    device_secret: string;
  }) => http.post<never, Record<string, unknown>>('/devices', payload),

  batchRegister: (payload: {
    product_key: string;
    project_id: string;
    parent_device_id?: string | null;
    devices: Array<{ device_key: string; name?: string; device_secret?: string }>;
  }) => http.post<never, BatchRegisterResponse>('/devices/batch', payload),

  update: (
    productKey: string,
    deviceKey: string,
    payload: {
      project_id?: string;
      parent_device_id?: string | null;
      name?: string;
      device_secret?: string;
      enabled?: boolean;
    }
  ) => http.put<never, { ok: boolean; device_id: string }>(`/devices/${encodeURIComponent(productKey)}/${encodeURIComponent(deviceKey)}`, payload),

  remove: (productKey: string, deviceKey: string) =>
    http.delete<never, { ok: boolean; device_id: string }>(`/devices/${encodeURIComponent(productKey)}/${encodeURIComponent(deviceKey)}`),

  listSubDevices: (productKey: string, deviceKey: string) =>
    http.get<never, DeviceItem[]>(`/gateways/${encodeURIComponent(productKey)}/${encodeURIComponent(deviceKey)}/sub-devices`),

  invokeService: (productKey: string, deviceKey: string, serviceId: string, params: Record<string, unknown>) =>
    http.post<never, Record<string, unknown>>(
      `/products/${encodeURIComponent(productKey)}/devices/${encodeURIComponent(deviceKey)}/services/${encodeURIComponent(serviceId)}`,
      params
    )
};
