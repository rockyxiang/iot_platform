import { http } from './request';

export interface RoleDto {
  role_key: string;
  name: string;
  description?: string;
  permissions: string[];
  builtin: boolean;
}

export interface TenantMemberDto {
  user_id: string;
  tenant_id: string;
  name: string;
  account: string;
  role_key: string;
  project_scope: string;
  enabled: boolean;
  created_at?: string;
}

export const rbacApi = {
  listRoles: () => http.get<never, RoleDto[]>('/rbac/roles'),
  upsertRole: (payload: { role_key: string; name: string; description?: string; permissions: string[] }) =>
    http.post<never, { ok: boolean; role_key: string }>('/rbac/roles', payload),
  deleteRole: (roleKey: string) =>
    http.delete<never, { ok: boolean; role_key: string }>(`/rbac/roles/${encodeURIComponent(roleKey)}`),

  listMembers: () => http.get<never, TenantMemberDto[]>('/rbac/members'),
  addMember: (payload: { name: string; account: string; role_key: string; project_scope: string }) =>
    http.post<never, { ok: boolean; user_id: string }>('/rbac/members', payload),
  updateMemberStatus: (userId: string, enabled: boolean) =>
    http.patch<never, { ok: boolean; user_id: string }>(`/rbac/members/${encodeURIComponent(userId)}/status`, { enabled }),
  deleteMember: (userId: string) =>
    http.delete<never, { ok: boolean; user_id: string }>(`/rbac/members/${encodeURIComponent(userId)}`)
};
