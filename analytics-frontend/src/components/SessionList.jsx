import SessionCard from './SessionCard';

export default function SessionList({ sessions, onSelect }) {
  if (!sessions || sessions.length === 0) {
    return (
      <div className="text-zinc-500 text-sm text-center py-8">
        No active sessions
      </div>
    );
  }

  return (
    <div className="space-y-3">
      {sessions.map((s) => (
        <SessionCard key={s.sessionId} session={s} onClick={onSelect} />
      ))}
    </div>
  );
}
