import { http } from './request';
import type { AuthUser } from '@/stores/authStore';

export interface LoginResponse {
  ok: boolean;
  token: string;
  user: AuthUser;
}

export const authApi = {
  login: (payload: { tenant_id: string; account: string; password: string }) =>
    http.post<never, LoginResponse>('/auth/login', payload),
  me: () => http.get<never, AuthUser>('/auth/me'),
  logout: () => http.post<never, { ok: boolean }>('/auth/logout')
};
