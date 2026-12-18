import { AlertTriangle, CheckCircle2, Inbox, Loader2, XCircle } from 'lucide-react';

export function LoadingState({ message = 'Loading data...' }) {
  return (
    <div className="flex flex-col items-center justify-center py-12 text-slate-400 bg-slate-900/50 border border-slate-800 rounded-xl">
      <Loader2 className="w-6 h-6 animate-spin text-indigo-400 mb-2" />
      <p className="text-sm">{message}</p>
    </div>
  );
}

export function EmptyState({ title = 'No items yet', description = 'Get started by creating or uploading an item above.', action }) {
  return (
    <div className="flex flex-col items-center justify-center py-12 px-4 text-center bg-slate-900/40 border border-dashed border-slate-800 rounded-xl">
      <Inbox className="w-8 h-8 text-slate-600 mb-2" />
      <h3 className="text-sm font-semibold text-slate-200">{title}</h3>
      <p className="text-xs text-slate-500 mt-1 max-w-md">{description}</p>
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

export function ErrorState({ message = 'Something went wrong.', onRetry }) {
  return (
    <div className="flex items-start gap-3 p-4 rounded-xl bg-red-950/50 border border-red-900/80 text-red-200 text-sm">
      <XCircle className="w-5 h-5 text-red-400 shrink-0 mt-0.5" />
      <div className="flex-1">
        <div className="font-medium">Unable to load view</div>
        <div className="text-xs text-red-300/90 mt-0.5">{message}</div>
      </div>
      {onRetry && (
        <button onClick={onRetry} className="px-3 py-1 text-xs rounded-lg bg-red-900/60 hover:bg-red-800 text-red-100">
          Retry
        </button>
      )}
    </div>
  );
}

export function StatusBanner({ banner, onDismiss }) {
  if (!banner) return null;
  const styles =
    banner.type === 'error'
      ? 'bg-red-950/80 text-red-200 border-red-800'
      : banner.type === 'warning'
      ? 'bg-amber-950/80 text-amber-200 border-amber-800'
      : 'bg-emerald-950/80 text-emerald-200 border-emerald-800';
  const Icon =
    banner.type === 'error' ? XCircle : banner.type === 'warning' ? AlertTriangle : CheckCircle2;

  return (
    <div className={`mb-5 p-3.5 rounded-xl text-sm border flex items-start gap-2.5 ${styles}`}>
      <Icon className="w-4 h-4 shrink-0 mt-0.5" />
      <div className="flex-1">{banner.text}</div>
      {onDismiss && (
        <button onClick={onDismiss} className="text-xs opacity-70 hover:opacity-100">
          Dismiss
        </button>
      )}
    </div>
  );
}

export function Badge({ children, tone = 'slate' }) {
  const map = {
    slate: 'bg-slate-800 text-slate-300 border-slate-700',
    indigo: 'bg-indigo-950 text-indigo-300 border-indigo-800',
    emerald: 'bg-emerald-950 text-emerald-300 border-emerald-800',
    amber: 'bg-amber-950 text-amber-300 border-amber-800',
    red: 'bg-red-950 text-red-300 border-red-800',
    purple: 'bg-purple-950 text-purple-300 border-purple-800',
  };
  return (
    <span className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-medium border ${map[tone] || map.slate}`}>
      {children}
    </span>
  );
}
