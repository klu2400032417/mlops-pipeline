import React, { useEffect, useState } from 'react';
import {
  AlertTriangle, Check, Copy, GitCompare, Key, Rocket, ShieldAlert, Trash2, X,
} from 'lucide-react';
import api, { API_BASE_URL, extractErrorMessage, parseJsonSafe, unwrapPage } from '../api';
import { Badge, EmptyState, ErrorState, LoadingState } from '../components/UiState';

export default function ModelsPage({ user, activeProjectId, notify }) {
  const [models, setModels] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [reviewComments, setReviewComments] = useState({});

  // Comparison state
  const [leftId, setLeftId] = useState('');
  const [rightId, setRightId] = useState('');
  const [comparison, setComparison] = useState(null);

  // Copy API Key panel state
  const [apiModel, setApiModel] = useState(null);
  const [apiKeys, setApiKeys] = useState([]);
  const [newKeyName, setNewKeyName] = useState('');
  const [revealedKey, setRevealedKey] = useState(null);
  const [sampleSchema, setSampleSchema] = useState(null);

  // Drift alerts panel state
  const [driftModel, setDriftModel] = useState(null);
  const [driftAlerts, setDriftAlerts] = useState([]);

  const canReview = user.role === 'ROLE_REVIEWER' || user.role === 'ROLE_ADMIN';

  const loadModels = async () => {
    setLoading(true);
    setError('');
    try {
      const url = activeProjectId ? `/models?projectId=${activeProjectId}&size=50` : '/models?size=50';
      const res = await api.get(url);
      const list = unwrapPage(res.data);
      setModels(list);
      if (list.length >= 2 && !leftId && !rightId) {
        setLeftId(String(list[0].id));
        setRightId(String(list[1].id));
      }
    } catch (err) {
      setError(extractErrorMessage(err, 'Failed to load model registry.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadModels();
  }, [activeProjectId]);

  const handleReview = async (id, approve) => {
    try {
      await api.post(`/models/${id}/review`, { approve, comment: reviewComments[id] || '' });
      notify('success', `Model #${id} ${approve ? 'approved' : 'rejected'}.`);
      loadModels();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Review decision failed.'));
    }
  };

  const handlePromote = async (id) => {
    try {
      await api.post(`/models/${id}/promote`);
      notify('success', `Model #${id} promoted to active production!`);
      loadModels();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Promotion failed.'));
    }
  };

  const handleCompare = async () => {
    if (!leftId || !rightId || leftId === rightId) {
      return notify('error', 'Select two distinct model versions to compare.');
    }
    try {
      const res = await api.get(`/models/compare?left=${leftId}&right=${rightId}`);
      setComparison(res.data);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to compare models.'));
    }
  };

  const openCopyApi = async (m) => {
    setApiModel(m);
    setRevealedKey(null);
    try {
      const [keysRes, schemaRes] = await Promise.all([
        api.get(`/models/${m.id}/api-keys`),
        api.get(`/models/${m.id}/schema`),
      ]);
      setApiKeys(keysRes.data || []);
      setSampleSchema(schemaRes.data);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to load API keys for this model.'));
    }
  };

  const handleCreateKey = async (e) => {
    e.preventDefault();
    if (!apiModel) return;
    try {
      const res = await api.post(`/models/${apiModel.id}/api-keys`, {
        name: newKeyName.trim() || 'Production Client',
        scopes: 'predict:read',
        expiresInDays: 90,
      });
      setRevealedKey(res.data.plainTextKey);
      setNewKeyName('');
      notify('success', 'Scoped API key generated. Copy it now—it will be masked afterward.');
      const keysRes = await api.get(`/models/${apiModel.id}/api-keys`);
      setApiKeys(keysRes.data || []);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to generate API key.'));
    }
  };

  const handleRevokeKey = async (keyId) => {
    try {
      await api.delete(`/models/api-keys/${keyId}`);
      notify('success', 'API key revoked.');
      const keysRes = await api.get(`/models/${apiModel.id}/api-keys`);
      setApiKeys(keysRes.data || []);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to revoke key.'));
    }
  };

  const openDriftAlerts = async (m) => {
    setDriftModel(m);
    try {
      const res = await api.get(`/models/${m.id}/drift-alerts?size=30`);
      setDriftAlerts(unwrapPage(res.data));
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to load drift alerts.'));
    }
  };

  const copyText = (text) => {
    navigator.clipboard?.writeText(text);
    notify('success', 'Copied to clipboard.');
  };

  const buildSampleFeatures = () => {
    const names = sampleSchema?.feature_names || [];
    const types = sampleSchema?.feature_types || {};
    const catOpts = sampleSchema?.categorical_options || {};
    const obj = {};
    names.forEach((n) => {
      if (types[n] === 'categorical') obj[n] = catOpts[n]?.[0] || 'example';
      else if (types[n] === 'text') obj[n] = 'sample text input';
      else obj[n] = 1.0;
    });
    return obj;
  };

  const curlSnippet = apiModel
    ? `curl -X POST "${API_BASE_URL}/models/${apiModel.id}/predict" \\\n  -H "Content-Type: application/json" \\\n  -H "X-API-Key: ${revealedKey || 'mlops_YOUR_API_KEY'}" \\\n  -H "X-Model-Version: v${apiModel.version}" \\\n  -d '${JSON.stringify({ features: buildSampleFeatures() })}'`
    : '';

  const pythonSnippet = apiModel
    ? `import requests\n\nresp = requests.post(\n    "${API_BASE_URL}/models/${apiModel.id}/predict",\n    headers={\n        "X-API-Key": "${revealedKey || 'mlops_YOUR_API_KEY'}",\n        "X-Model-Version": "v${apiModel.version}",\n    },\n    json={"features": ${JSON.stringify(buildSampleFeatures(), null, 8)}},\n    timeout=15,\n)\nprint(resp.json())`
    : '';

  const renderTrivy = (raw) => {
    const t = parseJsonSafe(raw, null);
    if (!t || Object.keys(t).length === 0) return <span className="text-[10px] text-slate-500">Not scanned</span>;
    return (
      <div className="flex flex-wrap gap-1 text-[10px] font-mono">
        <span className="px-1.5 py-0.5 rounded bg-red-950 text-red-300">C:{t.critical ?? 0}</span>
        <span className="px-1.5 py-0.5 rounded bg-amber-950 text-amber-300">H:{t.high ?? 0}</span>
        <span className="px-1.5 py-0.5 rounded bg-slate-800 text-slate-300">M:{t.medium ?? 0}</span>
        <span className="px-1.5 py-0.5 rounded bg-slate-900 text-slate-400">L:{t.low ?? 0}</span>
      </div>
    );
  };

  if (loading) return <LoadingState message="Loading model registry..." />;
  if (error) return <ErrorState message={error} onRetry={loadModels} />;

  return (
    <div className="space-y-6">
      {/* Side-by-Side Model Comparison Bar */}
      {models.length >= 2 && (
        <div className="bg-slate-900 border border-slate-800 rounded-xl p-4 space-y-3">
          <div className="flex flex-wrap items-end gap-3">
            <div className="flex-1 min-w-[180px]">
              <label className="block text-[11px] text-slate-400 mb-1">Compare Model A</label>
              <select value={leftId} onChange={(e) => setLeftId(e.target.value)} className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs">
                {models.map((m) => (
                  <option key={m.id} value={m.id}>#{m.id} v{m.version} — {m.algorithm} ({m.originType})</option>
                ))}
              </select>
            </div>
            <div className="flex-1 min-w-[180px]">
              <label className="block text-[11px] text-slate-400 mb-1">Compare Model B</label>
              <select value={rightId} onChange={(e) => setRightId(e.target.value)} className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs">
                {models.map((m) => (
                  <option key={m.id} value={m.id}>#{m.id} v{m.version} — {m.algorithm} ({m.originType})</option>
                ))}
              </select>
            </div>
            <button onClick={handleCompare} className="flex items-center gap-1.5 px-4 py-2 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-xs font-semibold">
              <GitCompare className="w-3.5 h-3.5" /> Side-by-Side Compare
            </button>
          </div>

          {comparison && (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4 pt-2">
              {['left', 'right'].map((side) => {
                const c = comparison[side];
                return (
                  <div key={side} className="p-4 bg-slate-950 border border-slate-800 rounded-xl space-y-2 text-xs">
                    <div className="flex items-center justify-between">
                      <span className="font-bold text-white">{c.name} ({c.version})</span>
                      <Badge tone={c.originType === 'USER_UPLOADED' ? 'purple' : 'indigo'}>
                        {c.originType === 'USER_UPLOADED' ? 'User Uploaded' : 'Trained on Platform'}
                      </Badge>
                    </div>
                    <div className="grid grid-cols-2 gap-2 text-[11px] text-slate-300">
                      <div>Algorithm: <span className="font-mono text-indigo-300">{c.algorithm}</span></div>
                      <div>Format: <span className="font-mono">{c.artifactFormat}</span></div>
                      <div>Artifact Size: <span>{(c.artifactSizeBytes / 1024).toFixed(1)} KB</span></div>
                      <div>Avg Latency: <span>{c.avgLatencyMs != null ? `${c.avgLatencyMs} ms` : '—'}</span></div>
                      <div>Dataset ID: <span>{c.datasetId ? `#${c.datasetId}` : 'BYOM'}</span></div>
                      <div>Drift Alerts: <span className={c.driftAlertsCount > 0 ? 'text-amber-400 font-semibold' : 'text-emerald-400'}>{c.driftAlertsCount}</span></div>
                    </div>
                    <div className="pt-1 border-t border-slate-800">
                      <div className="text-[10px] text-slate-500 mb-1">Metrics</div>
                      <div className="flex flex-wrap gap-2 font-mono text-[11px]">
                        {['accuracy', 'f1', 'precision', 'recall', 'mae', 'rmse', 'r2'].map((k) =>
                          c.metrics?.[k] != null ? (
                            <span key={k} className="px-2 py-0.5 rounded bg-slate-900 text-emerald-300">{k}: {c.metrics[k]}</span>
                          ) : null
                        )}
                      </div>
                    </div>
                    <div className="pt-1 border-t border-slate-800 flex items-center gap-2">
                      <span className="text-[10px] text-slate-500">Trivy CVEs:</span>
                      {renderTrivy(c.trivySummary)}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      )}

      {/* Registry Table */}
      {models.length === 0 ? (
        <EmptyState
          title="No models registered yet"
          description="Train a model on a dataset or upload a custom BYOM artifact from the Training & Pipelines page."
        />
      ) : (
        <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-800/60 text-slate-400 uppercase">
              <tr>
                <th className="px-4 py-3">Model / Version</th>
                <th className="px-4 py-3">Origin & Format</th>
                <th className="px-4 py-3">Primary Metric</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Trivy CVEs</th>
                <th className="px-4 py-3">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800">
              {models.map((m) => (
                <tr key={m.id} className="hover:bg-slate-800/30">
                  <td className="px-4 py-3">
                    <div className="font-semibold text-white">#{m.id} — {m.name}</div>
                    <div className="text-[10px] text-slate-400 font-mono">v{m.version} · {m.algorithm} · {(m.artifactSizeBytes / 1024).toFixed(1)} KB</div>
                  </td>
                  <td className="px-4 py-3 space-y-1">
                    <Badge tone={m.originType === 'USER_UPLOADED' ? 'purple' : 'indigo'}>
                      {m.originType === 'USER_UPLOADED' ? 'User Uploaded' : 'Trained on Platform'}
                    </Badge>
                    <div className="font-mono text-[10px] text-slate-400">.{m.artifactFormat} · {m.taskType}</div>
                  </td>
                  <td className="px-4 py-3">
                    <div className="text-emerald-300 font-semibold font-mono">
                      {m.primaryMetricName || 'score'}: {m.primaryMetricValue != null ? m.primaryMetricValue.toFixed(4) : 'N/A'}
                    </div>
                    <div className="text-[10px] text-slate-500">Latency: {m.avgLatencyMs != null ? `${m.avgLatencyMs} ms` : '—'}</div>
                  </td>
                  <td className="px-4 py-3 space-y-1">
                    <Badge tone={m.status === 'APPROVED' ? 'emerald' : m.status === 'REJECTED' || m.status === 'FAILED' ? 'red' : 'amber'}>
                      {m.status}
                    </Badge>
                    {m.isActive && <Badge tone="indigo">ACTIVE PROD</Badge>}
                  </td>
                  <td className="px-4 py-3">{renderTrivy(m.trivySummaryJson)}</td>
                  <td className="px-4 py-3 space-y-1.5">
                    {canReview && m.status === 'PENDING_REVIEW' && (
                      <div className="flex flex-col gap-1">
                        <input
                          value={reviewComments[m.id] || ''}
                          onChange={(e) => setReviewComments({ ...reviewComments, [m.id]: e.target.value })}
                          placeholder="Review note..."
                          className="px-2 py-1 bg-slate-950 border border-slate-700 rounded text-[10px] w-36"
                        />
                        <div className="flex gap-1">
                          <button onClick={() => handleReview(m.id, true)} className="px-2 py-1 rounded bg-emerald-900 hover:bg-emerald-800 text-emerald-200 flex items-center gap-0.5 text-[10px]">
                            <Check className="w-3 h-3" /> Approve
                          </button>
                          <button onClick={() => handleReview(m.id, false)} className="px-2 py-1 rounded bg-red-900 hover:bg-red-800 text-red-200 flex items-center gap-0.5 text-[10px]">
                            <X className="w-3 h-3" /> Reject
                          </button>
                        </div>
                      </div>
                    )}
                    <div className="flex flex-wrap gap-1">
                      {!m.isActive && (m.status === 'APPROVED' || canReview) && (
                        <button onClick={() => handlePromote(m.id)} className="px-2 py-1 rounded bg-indigo-900 hover:bg-indigo-800 text-indigo-200 flex items-center gap-1 text-[10px]">
                          <Rocket className="w-3 h-3" /> Promote
                        </button>
                      )}
                      <button onClick={() => openCopyApi(m)} className="px-2 py-1 rounded bg-slate-800 hover:bg-slate-700 text-emerald-300 flex items-center gap-1 text-[10px]">
                        <Key className="w-3 h-3" /> Copy API
                      </button>
                      <button onClick={() => openDriftAlerts(m)} className="px-2 py-1 rounded bg-slate-800 hover:bg-slate-700 text-amber-300 flex items-center gap-1 text-[10px]">
                        <ShieldAlert className="w-3 h-3" /> Drift
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {/* Copy API Key & Code Snippets Modal Panel */}
      {apiModel && (
        <div className="bg-slate-900 border border-emerald-800/70 rounded-xl p-5 space-y-4">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-bold text-white flex items-center gap-2">
                <Key className="w-4 h-4 text-emerald-400" /> Copy API & Scoped Keys — {apiModel.name} (v{apiModel.version})
              </h3>
              <p className="text-[11px] text-slate-400">Keys are stored SHA-256 hashed in PostgreSQL and scoped strictly to model #{apiModel.id}.</p>
            </div>
            <button onClick={() => setApiModel(null)} className="text-xs px-2.5 py-1 rounded bg-slate-800 text-slate-300">Close</button>
          </div>

          <form onSubmit={handleCreateKey} className="flex flex-wrap gap-2">
            <input
              value={newKeyName}
              onChange={(e) => setNewKeyName(e.target.value)}
              placeholder="Key name (e.g. Mobile App Prod)"
              className="flex-1 min-w-[200px] px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
            />
            <button type="submit" className="px-4 py-2 bg-emerald-600 hover:bg-emerald-500 rounded-lg text-xs font-semibold">
              Generate Scoped API Key
            </button>
          </form>

          {revealedKey && (
            <div className="p-3 rounded-lg bg-emerald-950/70 border border-emerald-700 text-xs flex flex-wrap items-center justify-between gap-2">
              <div>
                <div className="font-semibold text-emerald-300">Copy this API key now (shown once only):</div>
                <div className="font-mono text-white mt-0.5 break-all">{revealedKey}</div>
              </div>
              <button onClick={() => copyText(revealedKey)} className="px-3 py-1.5 rounded bg-emerald-800 hover:bg-emerald-700 text-white flex items-center gap-1">
                <Copy className="w-3 h-3" /> Copy Key
              </button>
            </div>
          )}

          {apiKeys.length > 0 && (
            <div className="bg-slate-950 border border-slate-800 rounded-lg divide-y divide-slate-800 text-xs">
              {apiKeys.map((k) => (
                <div key={k.id} className="p-2.5 flex items-center justify-between gap-2">
                  <div>
                    <span className="font-medium text-white">{k.name}</span>
                    <span className="ml-2 font-mono text-slate-400">{k.keyPrefix}</span>
                    <span className="ml-2"><Badge tone={k.revoked ? 'red' : 'emerald'}>{k.revoked ? 'REVOKED' : k.scopes}</Badge></span>
                  </div>
                  {!k.revoked && (
                    <button onClick={() => handleRevokeKey(k.id)} className="px-2 py-1 rounded bg-red-950 hover:bg-red-900 text-red-300 flex items-center gap-1 text-[11px]">
                      <Trash2 className="w-3 h-3" /> Revoke
                    </button>
                  )}
                </div>
              ))}
            </div>
          )}

          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            <div className="bg-slate-950 border border-slate-800 rounded-lg p-3">
              <div className="flex items-center justify-between mb-2">
                <span className="text-[11px] font-semibold text-indigo-300">cURL Snippet</span>
                <button onClick={() => copyText(curlSnippet)} className="text-[11px] text-slate-400 hover:text-white flex items-center gap-1">
                  <Copy className="w-3 h-3" /> Copy
                </button>
              </div>
              <pre className="text-[10px] font-mono text-emerald-300 overflow-x-auto whitespace-pre-wrap">{curlSnippet}</pre>
            </div>
            <div className="bg-slate-950 border border-slate-800 rounded-lg p-3">
              <div className="flex items-center justify-between mb-2">
                <span className="text-[11px] font-semibold text-indigo-300">Python (requests) Snippet</span>
                <button onClick={() => copyText(pythonSnippet)} className="text-[11px] text-slate-400 hover:text-white flex items-center gap-1">
                  <Copy className="w-3 h-3" /> Copy
                </button>
              </div>
              <pre className="text-[10px] font-mono text-sky-300 overflow-x-auto whitespace-pre-wrap">{pythonSnippet}</pre>
            </div>
          </div>
        </div>
      )}

      {/* Drift Alerts Panel */}
      {driftModel && (
        <div className="bg-slate-900 border border-amber-800/70 rounded-xl p-5 space-y-3">
          <div className="flex items-center justify-between">
            <h3 className="text-sm font-bold text-white flex items-center gap-2">
              <AlertTriangle className="w-4 h-4 text-amber-400" /> Drift Alerts — {driftModel.name} (v{driftModel.version})
            </h3>
            <button onClick={() => setDriftModel(null)} className="text-xs px-2.5 py-1 rounded bg-slate-800 text-slate-300">Close</button>
          </div>
          {driftAlerts.length === 0 ? (
            <p className="text-xs text-slate-400">No drift alerts recorded for this model yet.</p>
          ) : (
            <div className="divide-y divide-slate-800 bg-slate-950 border border-slate-800 rounded-lg text-xs">
              {driftAlerts.map((a) => (
                <div key={a.id} className="p-3 flex items-start justify-between gap-3">
                  <div>
                    <Badge tone={a.severity === 'HIGH' ? 'red' : a.severity === 'MEDIUM' ? 'amber' : 'slate'}>{a.severity} · {a.driftType}</Badge>
                    <div className="text-slate-200 mt-1">{a.message}</div>
                  </div>
                  <span className="text-[10px] text-slate-500 whitespace-nowrap">{new Date(a.createdAt).toLocaleString()}</span>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
