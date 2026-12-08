import { http } from './request';
import type { ProjectItem } from '@/types/iot';

export const projectApi = {
  list: () => http.get<never, ProjectItem[]>('/projects'),
  create: (payload: { project_id: string; name: string; description?: string }) =>
    http.post<never, { ok: boolean; project_id: string }>('/projects', payload)
};
