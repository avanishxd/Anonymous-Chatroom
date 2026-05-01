export default function SessionCard({ session, onClick }) {
  const nameA = session.nameA;
  const nameB = session.nameB;

  // Show "Name (hash)" if name available, otherwise just hash
  const labelA = nameA
    ? `${nameA} (${session.userA?.substring(0, 6)}…)`
    : session.userA;
  const labelB = nameB
    ? `${nameB} (${session.userB?.substring(0, 6)}…)`
    : session.userB;

  return (
    <div
      onClick={() => onClick(session.sessionId)}
      className="bg-white/5 hover:bg-white/10 border border-white/10 rounded-xl p-4 cursor-pointer transition-all duration-200 hover:border-sky-500/40"
    >
      <div className="flex items-center justify-between mb-2">
        <span className="text-xs font-mono text-sky-400 bg-sky-500/10 px-2 py-0.5 rounded-full">
          {session.sessionId?.substring(0, 8)}...
        </span>
        <span className="text-xs px-2 py-0.5 rounded-full bg-emerald-500/20 text-emerald-400 font-medium">
          {session.status}
        </span>
      </div>
      <div className="text-xs text-zinc-400 space-y-1">
        <p>Interest: <span className="text-zinc-300">{session.interest}</span></p>
        <p className="truncate">
          Users:{' '}
          <span className="text-zinc-300" title={`${session.userA} ↔ ${session.userB}`}>
            {labelA} ↔ {labelB}
          </span>
        </p>
      </div>
    </div>
  );
}
