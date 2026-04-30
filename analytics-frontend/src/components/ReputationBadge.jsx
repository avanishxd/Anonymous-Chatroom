export default function ReputationBadge({ trustScore }) {
  const score = trustScore ?? 50;
  const pct = Math.max(0, Math.min(100, score));

  let barColor = 'bg-emerald-500';
  let textColor = 'text-emerald-400';
  let label = 'HIGH';
  if (score <= 30) {
    barColor = 'bg-rose-500';
    textColor = 'text-rose-400';
    label = 'LOW';
  } else if (score <= 70) {
    barColor = 'bg-amber-500';
    textColor = 'text-amber-400';
    label = 'MEDIUM';
  }

  return (
    <div className="space-y-2">
      <div className="flex items-center justify-between">
        <span className="text-2xl font-bold text-white">{score}</span>
        <span className={`text-xs font-bold px-2 py-0.5 rounded-full ${textColor} bg-white/5`}>{label}</span>
      </div>
      <div className="w-full h-2.5 bg-white/10 rounded-full overflow-hidden">
        <div
          className={`h-full ${barColor} rounded-full transition-all duration-500`}
          style={{ width: `${pct}%` }}
        />
      </div>
    </div>
  );
}
