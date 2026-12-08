import { create } from 'zustand';
import type { ProjectItem } from '@/types/iot';

interface ScopeState {
  tenantId: string;
  projectId: string;
  projects: ProjectItem[];
  setTenantId: (tenantId: string) => void;
  setProjectId: (projectId: string) => void;
  setProjects: (projects: ProjectItem[]) => void;
}

export const useScopeStore = create<ScopeState>((set) => ({
  tenantId: localStorage.getItem('iot_tenant_id') || 'tenant_demo',
  projectId: localStorage.getItem('iot_project_id') || '',
  projects: [],
  setTenantId: (tenantId) => {
    localStorage.setItem('iot_tenant_id', tenantId);
    localStorage.removeItem('iot_project_id');
    set({ tenantId, projectId: '', projects: [] });
  },
  setProjectId: (projectId) => {
    if (projectId) localStorage.setItem('iot_project_id', projectId);
    else localStorage.removeItem('iot_project_id');
    set({ projectId });
  },
  setProjects: (projects) => set({ projects })
}));
