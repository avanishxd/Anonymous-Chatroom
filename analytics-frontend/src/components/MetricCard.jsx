export default function MetricCard({ label, value, color = 'green' }) {
  const colorMap = {
    green: 'from-emerald-500/20 to-emerald-600/10 border-emerald-500/30 text-emerald-400',
    yellow: 'from-amber-500/20 to-amber-600/10 border-amber-500/30 text-amber-400',
    red: 'from-rose-500/20 to-rose-600/10 border-rose-500/30 text-rose-400',
    blue: 'from-sky-500/20 to-sky-600/10 border-sky-500/30 text-sky-400',
  };

  return (
    <div className={`bg-gradient-to-br ${colorMap[color]} border rounded-2xl p-6 backdrop-blur-sm`}>
      <p className="text-3xl font-bold text-white tracking-tight">{value ?? '—'}</p>
      <p className="text-sm mt-1 opacity-80 font-medium">{label}</p>
    </div>
  );
}
