import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { fetchMetrics, fetchSessions, fetchEvents } from '../services/api';
import MetricCard from '../components/MetricCard';
import SessionList from '../components/SessionList';
import EventFeed from '../components/EventFeed';

function metricColor(key, value) {
  if (key === 'toxicityRate') return value > 20 ? 'red' : value > 5 ? 'yellow' : 'green';
  if (key === 'averageTrustScore') return value < 30 ? 'red' : value < 60 ? 'yellow' : 'green';
  if (key === 'matchRate') return value < 30 ? 'red' : value < 70 ? 'yellow' : 'green';
  if (key === 'activeSessions') return 'blue';
  return 'green';
}

export default function Dashboard() {
  const [metrics, setMetrics] = useState(null);
  const [sessions, setSessions] = useState([]);
  const [events, setEvents] = useState([]);
  const [searchHash, setSearchHash] = useState('');
  const navigate = useNavigate();

  useEffect(() => {
    if (localStorage.getItem('isAdmin') !== 'true') {
      navigate('/');
      return;
    }

    const load = async () => {
      try {
        const [m, s, e] = await Promise.all([fetchMetrics(), fetchSessions(), fetchEvents()]);
        setMetrics(m.data);
        setSessions(s.data);
        setEvents(e.data);
      } catch (err) {
        console.error('Failed to fetch dashboard data', err);
      }
    };

    load();
    const interval = setInterval(load, 3000);
    return () => clearInterval(interval);
  }, [navigate]);

  const handleLogout = () => {
    localStorage.removeItem('isAdmin');
    navigate('/');
  };

  const handleSearch = (e) => {
    e.preventDefault();
    if (searchHash.trim()) {
      navigate(`/user/${searchHash.trim()}`);
    }
  };

  const metricItems = metrics
    ? [
        { key: 'activeSessions', label: 'Active Sessions', value: metrics.activeSessions },
        { key: 'messagesPerSecond', label: 'Messages / sec', value: metrics.messagesPerSecond },
        { key: 'matchRate', label: 'Match Rate %', value: metrics.matchRate },
        { key: 'toxicityRate', label: 'Toxicity Rate %', value: metrics.toxicityRate },
        { key: 'averageTrustScore', label: 'Avg Trust Score', value: metrics.averageTrustScore },
      ]
    : [];

  return (
    <div className="min-h-screen bg-zinc-950 text-white">
      {/* Header */}
      <header className="border-b border-white/10 bg-zinc-900/50 backdrop-blur-sm sticky top-0 z-10">
        <div className="max-w-7xl mx-auto px-6 py-4 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="w-8 h-8 rounded-lg bg-sky-500/20 flex items-center justify-center">
              <svg className="w-4 h-4 text-sky-400" fill="none" viewBox="0 0 24 24" strokeWidth={2} stroke="currentColor">
                <path strokeLinecap="round" strokeLinejoin="round" d="M3.75 3v11.25A2.25 2.25 0 006 16.5h2.25M3.75 3h-1.5m1.5 0h16.5m0 0h1.5m-1.5 0v11.25A2.25 2.25 0 0118 16.5h-2.25m-7.5 0h7.5m-7.5 0l-1 3m8.5-3l1 3m0 0l.5 1.5m-.5-1.5h-9.5m0 0l-.5 1.5" />
              </svg>
            </div>
            <h1 className="text-lg font-bold">Analytics Dashboard</h1>
            <span className="text-[10px] px-2 py-0.5 rounded-full bg-emerald-500/20 text-emerald-400 font-medium animate-pulse">LIVE</span>
          </div>

          <div className="flex-1 max-w-md mx-8">
            <form onSubmit={handleSearch} className="relative">
              <input
                type="text"
                placeholder="Enter fingerprint hash"
                value={searchHash}
                onChange={(e) => setSearchHash(e.target.value)}
                className="w-full bg-zinc-800/50 border border-white/10 rounded-lg pl-4 pr-10 py-1.5 text-sm focus:outline-none focus:border-sky-500/50 transition-colors"
              />
              <button type="submit" className="absolute right-2 top-1/2 -translate-y-1/2 text-zinc-400 hover:text-white cursor-pointer">
                <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" strokeWidth={2} stroke="currentColor">
                  <path strokeLinecap="round" strokeLinejoin="round" d="M21 21l-5.197-5.197m0 0A7.5 7.5 0 105.196 5.196a7.5 7.5 0 0010.607 10.607z" />
                </svg>
              </button>
            </form>
          </div>

          <button onClick={handleLogout} className="text-sm text-zinc-400 hover:text-white transition-colors cursor-pointer">
            Logout
          </button>
        </div>
      </header>

      <main className="max-w-7xl mx-auto px-6 py-8 space-y-8">
        {/* Metrics Row */}
        <section>
          <h2 className="text-sm font-semibold text-zinc-500 uppercase tracking-wider mb-4">System Metrics</h2>
          <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-5 gap-4">
            {metricItems.map((m) => (
              <MetricCard key={m.key} label={m.label} value={m.value} color={metricColor(m.key, m.value)} />
            ))}
          </div>
        </section>

        {/* Sessions + Events Grid */}
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
          {/* Sessions (2 cols) */}
          <section className="lg:col-span-2 bg-zinc-900/50 border border-white/10 rounded-2xl p-6">
            <div className="flex items-center justify-between mb-4">
              <h2 className="text-sm font-semibold text-zinc-500 uppercase tracking-wider">Active Sessions</h2>
              <span className="text-xs text-zinc-500">{sessions.length} sessions</span>
            </div>
            <SessionList sessions={sessions} onSelect={(id) => navigate(`/session/${id}`)} />
          </section>

          {/* Events (1 col) */}
          <section className="bg-zinc-900/50 border border-white/10 rounded-2xl p-6">
            <h2 className="text-sm font-semibold text-zinc-500 uppercase tracking-wider mb-4">Event Feed</h2>
            <EventFeed events={events} />
          </section>
        </div>
      </main>
    </div>
  );
}
