import axios from 'axios';
import { useScopeStore } from '@/stores/scopeStore';
import { useAuthStore } from '@/stores/authStore';

/**
 * 统一 Axios 实例：自动注入 Bearer Token 与项目空间 Header，401 自动跳回登录页
 */
export const http = axios.create({
  baseURL: '/api/v1',
  timeout: 10000
});

http.interceptors.request.use((config) => {
  const { projectId } = useScopeStore.getState();
  const { token } = useAuthStore.getState();
  config.headers = config.headers || {};
  if (token) {
    config.headers['Authorization'] = `Bearer ${token}`;
  }
  if (projectId) {
    config.headers['X-Project-Id'] = projectId;
  }
  return config;
});

http.interceptors.response.use(
  (resp) => resp.data,
  (err) => {
    if (err.response?.status === 401 && !window.location.pathname.startsWith('/login')) {
      useAuthStore.getState().clearSession();
      window.location.href = '/login';
    }
    const serverMsg = err.response?.data?.msg || err.response?.data?.err || err.message || '请求失败';
    return Promise.reject(new Error(serverMsg));
  }
);
