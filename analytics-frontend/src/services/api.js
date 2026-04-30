import axios from 'axios';

const API_BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080';

const api = axios.create({
  baseURL: API_BASE_URL,
  timeout: 5000,
  headers: { 'Content-Type': 'application/json' },
});

export const fetchMetrics = () => api.get('/admin/metrics');
export const fetchSessions = () => api.get('/admin/sessions');
export const fetchSessionDetail = (id) => api.get(`/admin/session/${id}`);
export const fetchEvents = () => api.get('/admin/events');
export const fetchUserReputation = (hash) => api.get(`/admin/user/${hash}`);

export default api;
