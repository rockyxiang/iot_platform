import { http } from './request';
import type { EventLogItem, ServiceLogItem } from '@/types/iot';

export const auditApi = {
  listEvents: (params?: { eventId?: string; level?: string; limit?: number }) =>
    http.get<never, EventLogItem[]>('/events', { params }),
  listServiceLogs: (params?: { productKey?: string; deviceKey?: string; limit?: number }) =>
    http.get<never, ServiceLogItem[]>('/service-logs', { params })
};
