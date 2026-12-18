import axios from 'axios';

export const API_BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:2000/api/v1';

const api = axios.create({
  baseURL: API_BASE_URL,
});

api.interceptors.request.use((config) => {
  const token = localStorage.getItem('token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

api.interceptors.response.use(
  (res) => res,
  (err) => {
    if (err.response?.status === 401 && !err.config?.url?.includes('/auth/')) {
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      window.dispatchEvent(new Event('mlops-auth-expired'));
    }
    return Promise.reject(err);
  }
);

export const unwrapPage = (data) => {
  if (Array.isArray(data)) return data;
  if (data && Array.isArray(data.content)) return data.content;
  return [];
};

export const extractErrorMessage = (err, fallback = 'Operation failed. Please try again.') => {
  const d = err?.response?.data;
  if (!d) return err?.message || fallback;
  if (d.fieldErrors && Object.keys(d.fieldErrors).length > 0) {
    return Object.entries(d.fieldErrors).map(([k, v]) => `${k}: ${v}`).join(' · ');
  }
  return d.message || d.detail || fallback;
};

export const parseJsonSafe = (str, fallback) => {
  if (!str) return fallback;
  if (typeof str === 'object') return str;
  try {
    return JSON.parse(str);
  } catch {
    return fallback;
  }
};

export default api;
