import { useState, useEffect } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { fetchSessionDetail } from '../services/api';
import ReputationBadge from '../components/ReputationBadge';

export default function SessionDetail() {
  const { id } = useParams();
  const navigate = useNavigate();
  const [detail, setDetail] = useState(null);
  const [error, setError] = useState('');

  useEffect(() => {
    if (localStorage.getItem('isAdmin') !== 'true') {
      navigate('/');
      return;
    }

    const load = async () => {
      try {
        const res = await fetchSessionDetail(id);
        if (res.data.error) {
          setError(res.data.error);
        } else {
          setDetail(res.data);
        }
      } catch (err) {
        setError('Failed to load session');
      }
    };

    load();
    const interval = setInterval(load, 3000);
    return () => clearInterval(interval);
  }, [id, navigate]);

  return (
    <div className="min-h-screen bg-zinc-950 text-white">
      {/* Header */}
      <header className="border-b border-white/10 bg-zinc-900/50 backdrop-blur-sm">
        <div className="max-w-4xl mx-auto px-6 py-4 flex items-center gap-4">
          <button
            onClick={() => navigate('/dashboard')}
            className="text-zinc-400 hover:text-white transition-colors cursor-pointer"
          >
            ← Back
          </button>
          <h1 className="text-lg font-bold">Session Detail</h1>
          <span className="text-xs font-mono text-sky-400 bg-sky-500/10 px-2 py-0.5 rounded-full">
            {id?.substring(0, 12)}...
          </span>
        </div>
      </header>

      <main className="max-w-4xl mx-auto px-6 py-10">
        {error && (
          <div className="bg-rose-500/10 border border-rose-500/20 rounded-xl p-6 text-center">
            <p className="text-rose-400">{error}</p>
          </div>
        )}

        {detail && detail.users && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            {detail.users.map((user, idx) => {
              const label = idx === 0 ? 'A' : 'B';
              const colorClass = idx === 0
                ? 'bg-sky-500/20 text-sky-400'
                : 'bg-violet-500/20 text-violet-400';
              const displayName = user.displayName;
              const initial = displayName
                ? displayName.charAt(0).toUpperCase()
                : label;

              return (
                <div key={user.fingerprintHash} className="bg-zinc-900/60 border border-white/10 rounded-2xl p-8">
                  <div className="flex items-center gap-3 mb-4">
                    <div className={`w-10 h-10 rounded-full flex items-center justify-center text-lg font-bold ${colorClass}`}>
                      {initial}
                    </div>
                    <div>
                      <div className="flex items-center gap-2">
                        <p className="text-sm font-semibold text-white">
                          User {label}
                        </p>
                        {displayName && (
                          <span className="text-xs font-medium bg-emerald-500/15 text-emerald-400 px-2 py-0.5 rounded-full">
                            {displayName}
                          </span>
                        )}
                      </div>
                      <p className="text-xs font-mono text-zinc-500 break-all mt-1">{user.fingerprintHash}</p>
                    </div>
                  </div>

                  {/* Display name banner */}
                  {displayName && (
                    <div className="mb-4 bg-white/5 border border-white/10 rounded-lg px-4 py-2.5 flex items-center gap-2">
                      <span className="text-zinc-400 text-xs">Display Name:</span>
                      <span className="text-white font-medium text-sm">{displayName}</span>
                    </div>
                  )}

                  <ReputationBadge trustScore={user.trustScore} />
                </div>
              );
            })}
          </div>
        )}
      </main>
    </div>
  );
}
