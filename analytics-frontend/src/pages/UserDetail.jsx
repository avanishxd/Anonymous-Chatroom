import { useState, useEffect } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { fetchUserReputation } from '../services/api';
import ReputationBadge from '../components/ReputationBadge';

export default function UserDetail() {
  const { hash } = useParams();
  const navigate = useNavigate();
  const [user, setUser] = useState(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (localStorage.getItem('isAdmin') !== 'true') {
      navigate('/');
      return;
    }

    const loadUser = async () => {
      setLoading(true);
      setError('');
      try {
        const res = await fetchUserReputation(hash);
        setUser(res.data);
      } catch (err) {
        if (err.response && err.response.status === 404) {
          setError('User not found');
        } else {
          setError('Failed to load user data');
        }
      } finally {
        setLoading(false);
      }
    };

    loadUser();
  }, [hash, navigate]);

  const handleCopy = () => {
    if (hash) {
      navigator.clipboard.writeText(hash);
    }
  };

  const shortHash = hash ? `${hash.substring(0, 8)}...${hash.substring(hash.length - 8)}` : '';

  return (
    <div className="min-h-screen bg-zinc-950 text-white">
      {/* Header */}
      <header className="border-b border-white/10 bg-zinc-900/50 backdrop-blur-sm sticky top-0 z-10">
        <div className="max-w-4xl mx-auto px-6 py-4 flex items-center gap-4">
          <button
            onClick={() => navigate('/dashboard')}
            className="text-zinc-400 hover:text-white transition-colors cursor-pointer"
          >
            ← Back
          </button>
          <h1 className="text-lg font-bold">User Lookup</h1>
        </div>
      </header>

      <main className="max-w-4xl mx-auto px-6 py-10">
        {loading && (
          <div className="text-center text-zinc-500 py-10">
            <p>Loading...</p>
          </div>
        )}

        {error && !loading && (
          <div className="bg-rose-500/10 border border-rose-500/20 rounded-xl p-6 text-center">
            <p className="text-rose-400">{error}</p>
          </div>
        )}

        {user && !loading && (
          <div className="bg-zinc-900/60 border border-white/10 rounded-2xl p-8 max-w-2xl mx-auto">
            <div className="flex items-start justify-between mb-8 pb-6 border-b border-white/10">
              <div>
                <p className="text-sm font-semibold text-zinc-400 uppercase tracking-wider mb-2">Fingerprint Hash</p>
                <div className="flex items-center gap-3">
                  <span className="text-xl font-mono text-white bg-white/5 px-3 py-1 rounded-lg">
                    {shortHash}
                  </span>
                  <button 
                    onClick={handleCopy}
                    className="p-2 bg-sky-500/10 hover:bg-sky-500/20 text-sky-400 rounded-lg transition-colors cursor-pointer"
                    title="Copy full hash"
                  >
                    <svg className="w-5 h-5" fill="none" viewBox="0 0 24 24" strokeWidth={2} stroke="currentColor">
                      <path strokeLinecap="round" strokeLinejoin="round" d="M15.75 17.25v3.375c0 .621-.504 1.125-1.125 1.125h-9.75a1.125 1.125 0 01-1.125-1.125V7.875c0-.621.504-1.125 1.125-1.125H6.75a9.06 9.06 0 011.5.124m7.5 10.376h3.375c.621 0 1.125-.504 1.125-1.125V11.25c0-4.46-3.243-8.161-7.5-8.876a9.06 9.06 0 00-1.5-.124H9.375c-.621 0-1.125.504-1.125 1.125v3.5m7.5 10.375H9.375a1.125 1.125 0 01-1.125-1.125v-9.25m12 6.625v-1.875a3.375 3.375 0 00-3.375-3.375h-1.5a1.125 1.125 0 01-1.125-1.125v-1.5a3.375 3.375 0 00-3.375-3.375H9.75" />
                    </svg>
                  </button>
                </div>
              </div>
            </div>

            <div className="mb-8">
              <ReputationBadge trustScore={user.trustScore} />
            </div>

            <div className="grid grid-cols-2 gap-4">
              <div className="bg-white/5 border border-white/10 rounded-xl p-4">
                <p className="text-zinc-500 text-xs font-semibold uppercase mb-1">Toxic Count</p>
                <p className="text-2xl font-bold text-white">{user.toxicCount}</p>
              </div>
              <div className="bg-white/5 border border-white/10 rounded-xl p-4">
                <p className="text-zinc-500 text-xs font-semibold uppercase mb-1">Reports Count</p>
                <p className="text-2xl font-bold text-white">{user.reportsCount}</p>
              </div>
              <div className="bg-white/5 border border-white/10 rounded-xl p-4">
                <p className="text-zinc-500 text-xs font-semibold uppercase mb-1">Sessions</p>
                <p className="text-2xl font-bold text-white">{user.sessionsCompleted}</p>
              </div>
              <div className="bg-white/5 border border-white/10 rounded-xl p-4">
                <p className="text-zinc-500 text-xs font-semibold uppercase mb-1">Last Updated</p>
                <p className="text-sm font-medium text-white truncate" title={user.lastUpdated || 'Never'}>
                  {user.lastUpdated ? new Date(user.lastUpdated).toLocaleString() : 'Never'}
                </p>
              </div>
            </div>
          </div>
        )}
      </main>
    </div>
  );
}
