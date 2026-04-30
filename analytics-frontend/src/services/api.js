import axios from 'axios';

const api = axios.create({
  baseURL: 'http://localhost:8080',
  timeout: 5000,
  headers: { 'Content-Type': 'application/json' },
});

export const fetchMetrics = () => api.get('/admin/metrics');
export const fetchSessions = () => api.get('/admin/sessions');
export const fetchSessionDetail = (id) => api.get(`/admin/session/${id}`);
export const fetchEvents = () => api.get('/admin/events');
export const fetchUserReputation = (hash) => api.get(`/admin/user/${hash}`);

export default api;
