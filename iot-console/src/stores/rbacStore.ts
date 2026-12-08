import { create } from 'zustand';
import type { RoleDto } from '@/api/rbac';

export interface PermissionDef {
  code: string;
  label: string;
}

export const PERMISSIONS_CATALOG: PermissionDef[] = [
  { code: 'project:manage', label: '项目空间管理' },
  { code: 'product:write', label: '产品与物模型编辑' },
  { code: 'device:write', label: '设备注册 / 批量导入' },
  { code: 'device:invoke', label: '远程指令下发调试' },
  { code: 'rule:manage', label: '数据转发规则配置' },
  { code: 'log:read', label: '事件与审计日志查看' },
  { code: 'rbac:manage', label: '用户与角色权限管理' }
];

const FALLBACK_ROLES: RoleDto[] = [
  {
    role_key: 'tenant_admin',
    name: '租户管理员',
    description: '拥有当前租户下全部管理与控制权限',
    permissions: PERMISSIONS_CATALOG.map((p) => p.code),
    builtin: true
  },
  {
    role_key: 'ops_engineer',
    name: '运维工程师',
    description: '负责设备入网、批量导入、远程调试与日志排查',
    permissions: ['device:write', 'device:invoke', 'rule:manage', 'log:read'],
    builtin: true
  },
  {
    role_key: 'viewer',
    name: '只读观察员',
    description: '仅可查看概览、设备影子与日志，禁止写操作与控制下发',
    permissions: ['log:read'],
    builtin: true
  }
];

interface RbacState {
  currentRoleKey: string;
  roles: RoleDto[];
  setCurrentRoleKey: (roleKey: string) => void;
  setRoles: (roles: RoleDto[]) => void;
  hasPerm: (code: string) => boolean;
}

export const useRbacStore = create<RbacState>((set, get) => ({
  currentRoleKey: localStorage.getItem('iot_role_key') || 'tenant_admin',
  roles: FALLBACK_ROLES,
  setCurrentRoleKey: (roleKey) => {
    localStorage.setItem('iot_role_key', roleKey);
    set({ currentRoleKey: roleKey });
  },
  setRoles: (roles) => set({ roles: roles.length ? roles : FALLBACK_ROLES }),
  hasPerm: (code) => {
    const role = get().roles.find((r) => r.role_key === get().currentRoleKey);
    return role ? role.permissions.includes(code) : false;
  }
}));
