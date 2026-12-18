import { useEffect, useState } from 'react';
import { Settings, ShieldCheck, Users } from 'lucide-react';
import api, { extractErrorMessage, unwrapPage } from '../api';
import { Badge, EmptyState, ErrorState, LoadingState } from '../components/UiState';

export default function AdminPage({ notify }) {
  const [subTab, setSubTab] = useState('audit');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [auditLogs, setAuditLogs] = useState([]);
  const [users, setUsers] = useState([]);
  const [configs, setConfigs] = useState([]);
  const [health, setHealth] = useState(null);
  const [draftValues, setDraftValues] = useState({});

  const loadAll = async () => {
    setLoading(true);
    setError('');
    try {
      const [logsRes, usersRes, cfgRes, healthRes] = await Promise.all([
        api.get('/admin/audit-logs?size=100'),
        api.get('/admin/users?size=100'),
        api.get('/admin/config'),
        api.get('/admin/system-health'),
      ]);
      setAuditLogs(unwrapPage(logsRes.data));
      setUsers(unwrapPage(usersRes.data));
      setConfigs(cfgRes.data || []);
      const map = {};
      (cfgRes.data || []).forEach((c) => { map[c.configKey] = c.configValue; });
      setDraftValues(map);
      setHealth(healthRes.data);
    } catch (err) {
      setError(extractErrorMessage(err, 'Failed to load admin console data.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadAll();
  }, []);

  const handleRoleChange = async (userId, role, active) => {
    try {
      await api.put(`/admin/users/${userId}/role`, { role, active });
      notify('success', 'User role/status updated.');
      loadAll();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to update user.'));
    }
  };

  const handleSaveConfig = async (cfg) => {
    try {
      await api.put(`/admin/config/${cfg.configKey}`, {
        value: draftValues[cfg.configKey],
        description: cfg.description,
      });
      notify('success', `Saved setting '${cfg.configKey}'.`);
      loadAll();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to update configuration.'));
    }
  };

  if (loading) return <LoadingState message="Loading Admin Console..." />;
  if (error) return <ErrorState message={error} onRetry={loadAll} />;

  return (
    <div className="space-y-6">
      {/* System Health Cards */}
      {health && (
        <div className="grid grid-cols-2 md:grid-cols-5 gap-3">
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-4">
            <div className="text-[11px] text-slate-400">Spring Boot API</div>
            <div className="text-lg font-bold text-emerald-400">{health.backend}</div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-4">
            <div className="text-[11px] text-slate-400">FastAPI ML Service</div>
            <div className={`text-lg font-bold ${health.mlService?.status === 'UP' ? 'text-emerald-400' : 'text-red-400'}`}>
              {health.mlService?.status || 'UNKNOWN'}
            </div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-4">
            <div className="text-[11px] text-slate-400">Users</div>
            <div className="text-lg font-bold text-white">{health.usersCount}</div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-4">
            <div className="text-[11px] text-slate-400">Pending Reviews</div>
            <div className="text-lg font-bold text-amber-400">{health.pendingReviews}</div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-4">
            <div className="text-[11px] text-slate-400">Drift Alerts</div>
            <div className="text-lg font-bold text-indigo-400">{health.driftAlertsCount}</div>
          </div>
        </div>
      )}

      {/* Sub-navigation */}
      <div className="flex gap-2">
        {[
          { id: 'audit', label: 'Audit Trail', icon: ShieldCheck },
          { id: 'users', label: 'User & Role Management', icon: Users },
          { id: 'config', label: 'Platform Policies', icon: Settings },
        ].map((t) => {
          const Icon = t.icon;
          return (
            <button
              key={t.id}
              onClick={() => setSubTab(t.id)}
              className={`flex items-center gap-1.5 px-3.5 py-2 rounded-lg text-xs font-medium border transition ${
                subTab === t.id
                  ? 'bg-indigo-950 text-indigo-300 border-indigo-700'
                  : 'bg-slate-900 text-slate-400 border-slate-800 hover:text-white'
              }`}
            >
              <Icon className="w-3.5 h-3.5" /> {t.label}
            </button>
          );
        })}
      </div>

      {subTab === 'audit' && (
        auditLogs.length === 0 ? (
          <EmptyState title="No audit logs yet" description="Actions will appear here automatically." />
        ) : (
          <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-800/60 text-slate-400 uppercase">
                <tr>
                  <th className="px-4 py-3">Timestamp</th>
                  <th className="px-4 py-3">Actor</th>
                  <th className="px-4 py-3">Action</th>
                  <th className="px-4 py-3">Target</th>
                  <th className="px-4 py-3">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {auditLogs.map((log) => (
                  <tr key={log.id} className="hover:bg-slate-800/30">
                    <td className="px-4 py-2.5 text-slate-400 whitespace-nowrap">{new Date(log.timestamp).toLocaleString()}</td>
                    <td className="px-4 py-2.5 font-medium text-indigo-300">{log.actorUsername}</td>
                    <td className="px-4 py-2.5 font-mono"><Badge tone="slate">{log.action}</Badge></td>
                    <td className="px-4 py-2.5 font-mono text-slate-400">{log.targetId || '—'}</td>
                    <td className="px-4 py-2.5 text-slate-300 max-w-md break-words">{log.details}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )
      )}

      {subTab === 'users' && (
        <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-800/60 text-xs text-slate-400 uppercase">
              <tr>
                <th className="px-4 py-3">ID</th>
                <th className="px-4 py-3">Username</th>
                <th className="px-4 py-3">Role</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800">
              {users.map((u) => (
                <tr key={u.id}>
                  <td className="px-4 py-3 font-mono text-xs">#{u.id}</td>
                  <td className="px-4 py-3 font-medium">{u.username}</td>
                  <td className="px-4 py-3">
                    <select
                      value={u.role}
                      onChange={(e) => handleRoleChange(u.id, e.target.value, u.active)}
                      className="px-2.5 py-1 bg-slate-950 border border-slate-700 rounded text-xs"
                    >
                      <option value="ROLE_USER">ROLE_USER</option>
                      <option value="ROLE_REVIEWER">ROLE_REVIEWER</option>
                      <option value="ROLE_ADMIN">ROLE_ADMIN</option>
                    </select>
                  </td>
                  <td className="px-4 py-3">
                    <Badge tone={u.active ? 'emerald' : 'red'}>{u.active ? 'ACTIVE' : 'DISABLED'}</Badge>
                  </td>
                  <td className="px-4 py-3">
                    <button
                      onClick={() => handleRoleChange(u.id, u.role, !u.active)}
                      className="text-xs px-2.5 py-1 rounded bg-slate-800 hover:bg-slate-700 text-slate-200"
                    >
                      {u.active ? 'Disable' : 'Enable'}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {subTab === 'config' && (
        <div className="bg-slate-900 border border-slate-800 rounded-xl divide-y divide-slate-800">
          {configs.map((cfg) => (
            <div key={cfg.configKey} className="p-4 flex flex-wrap items-center justify-between gap-4">
              <div className="flex-1 min-w-[240px]">
                <div className="font-mono text-xs text-indigo-300">{cfg.configKey}</div>
                <div className="text-xs text-slate-400 mt-0.5">{cfg.description}</div>
              </div>
              <div className="flex items-center gap-2">
                <input
                  value={draftValues[cfg.configKey] ?? ''}
                  onChange={(e) => setDraftValues({ ...draftValues, [cfg.configKey]: e.target.value })}
                  className="px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs font-mono w-40"
                />
                <button
                  onClick={() => handleSaveConfig(cfg)}
                  className="px-3 py-1.5 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-xs font-semibold"
                >
                  Save
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
