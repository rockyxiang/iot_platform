import { create } from 'zustand';
import { useScopeStore } from './scopeStore';
import { useRbacStore } from './rbacStore';

export interface AuthUser {
  user_id: string;
  tenant_id: string;
  account: string;
  name: string;
  role_key: string;
  role_name: string;
  permissions: string[];
}

interface AuthState {
  token: string;
  user: AuthUser | null;
  setSession: (token: string, user: AuthUser) => void;
  clearSession: () => void;
}

function loadStoredUser(): AuthUser | null {
  try {
    const raw = localStorage.getItem('iot_auth_user');
    return raw ? (JSON.parse(raw) as AuthUser) : null;
  } catch {
    return null;
  }
}

export const useAuthStore = create<AuthState>((set) => ({
  token: localStorage.getItem('iot_auth_token') || '',
  user: loadStoredUser(),
  setSession: (token, user) => {
    localStorage.setItem('iot_auth_token', token);
    localStorage.setItem('iot_auth_user', JSON.stringify(user));
    useScopeStore.getState().setTenantId(user.tenant_id);
    useRbacStore.getState().setCurrentRoleKey(user.role_key);
    set({ token, user });
  },
  clearSession: () => {
    localStorage.removeItem('iot_auth_token');
    localStorage.removeItem('iot_auth_user');
    set({ token: '', user: null });
  }
}));
