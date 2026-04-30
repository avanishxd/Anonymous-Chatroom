const typeColors = {
  'TOXIC MESSAGE': 'text-rose-400 bg-rose-500/10',
  'USER REPORTED': 'text-orange-400 bg-orange-500/10',
  'RAPID DISCONNECT': 'text-amber-400 bg-amber-500/10',
  'NEW MATCH': 'text-emerald-400 bg-emerald-500/10',
  'CHAT ENDED': 'text-zinc-400 bg-zinc-500/10',
  'MESSAGE SENT': 'text-sky-400 bg-sky-500/10',
};

function formatTime(ts) {
  if (!ts) return '';
  const d = new Date(typeof ts === 'number' ? ts : ts);
  return d.toLocaleTimeString();
}

export default function EventFeed({ events }) {
  if (!events || events.length === 0) {
    return <div className="text-zinc-500 text-sm text-center py-6">No recent events</div>;
  }

  return (
    <div className="space-y-2">
      {events.map((e, i) => (
        <div key={i} className="flex items-start gap-3 bg-white/5 rounded-lg px-3 py-2">
          <span className={`text-[10px] font-bold px-2 py-0.5 rounded-full whitespace-nowrap ${typeColors[e.type] || 'text-zinc-400 bg-zinc-500/10'}`}>
            {e.type}
          </span>
          <div className="flex-1 min-w-0">
            <p className="text-xs text-zinc-400 truncate">
              {e.actor && <span className="font-mono text-zinc-300">{e.actor} </span>}
              {e.details || ''}
            </p>
          </div>
          <span className="text-[10px] text-zinc-500 whitespace-nowrap">{formatTime(e.time)}</span>
        </div>
      ))}
    </div>
  );
}
