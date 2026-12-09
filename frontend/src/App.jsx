import React, { useState, useEffect } from 'react';
import api from './api';
import {
  Activity, Database, Play, RotateCcw, ShieldCheck,
  Upload, Cpu, LogOut, CheckCircle2, XCircle, Clock
} from 'lucide-react';

export default function App() {
  const [user, setUser] = useState(() => {
    const saved = localStorage.getItem('user');
    return saved ? JSON.parse(saved) : null;
  });
  const [authMode, setAuthMode] = useState('login');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [activeTab, setActiveTab] = useState('pipelines');

  const [datasets, setDatasets] = useState([]);
  const [runs, setRuns] = useState([]);
  const [auditLogs, setAuditLogs] = useState([]);
  const [health, setHealth] = useState('CHECKING');
  const [banner, setBanner] = useState(null);

  // Upload & Trigger form state
  const [file, setFile] = useState(null);
  const [schemaVersion, setSchemaVersion] = useState('v1.0');
  const [selectedDatasetId, setSelectedDatasetId] = useState('');
  const [minAccuracy, setMinAccuracy] = useState('0.85');

  // Inference Playground state (Iris default features)
  const [featuresJson, setFeaturesJson] = useState(
    JSON.stringify({
      "sepal length (cm)": 5.1,
      "sepal width (cm)": 3.5,
      "petal length (cm)": 1.4,
      "petal width (cm)": 0.2
    }, null, 2)
  );
  const [predictionResult, setPredictionResult] = useState(null);

  const notify = (type, text) => {
    setBanner({ type, text });
    setTimeout(() => setBanner(null), 5000);
  };

  const fetchAllData = async () => {
    try {
      const [healthRes, dsRes, runsRes] = await Promise.all([
        api.get('/health'),
        api.get('/datasets'),
        api.get('/pipelines'),
      ]);
      setHealth(healthRes.data.status || 'UP');
      setDatasets(dsRes.data);
      setRuns(runsRes.data);
      if (dsRes.data.length > 0 && !selectedDatasetId) {
        setSelectedDatasetId(String(dsRes.data[0].id));
      }
      if (user?.role === 'ROLE_ADMIN') {
        const logsRes = await api.get('/admin/audit-logs');
        setAuditLogs(logsRes.data);
      }
    } catch (err) {
      if (err.response?.status === 401 || err.response?.status === 403) {
        handleLogout();
      }
    }
  };

  useEffect(() => {
    if (user) fetchAllData();
  }, [user]);

  const handleAuth = async (e) => {
    e.preventDefault();
    try {
      const endpoint = authMode === 'login' ? '/auth/login' : '/auth/register';
      const res = await api.post(endpoint, { username, password });
      localStorage.setItem('token', res.data.token);
      const userObj = { username: res.data.username, role: res.data.role };
      localStorage.setItem('user', JSON.stringify(userObj));
      setUser(userObj);
      notify('success', `Welcome, ${res.data.username}!`);
    } catch (err) {
      notify('error', err.response?.data?.message || 'Authentication failed');
    }
  };

  const handleLogout = () => {
    localStorage.removeItem('token');
    localStorage.removeItem('user');
    setUser(null);
  };

  const handleUploadDataset = async (e) => {
    e.preventDefault();
    if (!file) return notify('error', 'Please select a .csv file first');
    const formData = new FormData();
    formData.append('file', file);
    formData.append('schemaVersion', schemaVersion);
    try {
      await api.post('/datasets/upload', formData);
      notify('success', 'Dataset uploaded and verified via SHA-256');
      setFile(null);
      fetchAllData();
    } catch (err) {
      notify('error', err.response?.data?.message || 'Dataset upload failed');
    }
  };

  const handleTriggerPipeline = async (e) => {
    e.preventDefault();
    if (!selectedDatasetId) return notify('error', 'Select a dataset first');
    try {
      await api.post('/pipelines/trigger', {
        datasetId: Number(selectedDatasetId),
        minAccuracyThreshold: parseFloat(minAccuracy),
      });
      notify('success', 'GitHub Actions CI/CD workflow dispatched!');
      fetchAllData();
    } catch (err) {
      notify('error', err.response?.data?.message || 'Failed to trigger pipeline');
    }
  };

  const handleRollback = async (runId) => {
    try {
      await api.post(`/admin/rollback/${runId}`);
      notify('success', `Rolled back production deployment to Run #${runId}`);
      fetchAllData();
    } catch (err) {
      notify('error', err.response?.data?.message || 'Rollback failed');
    }
  };

  const handlePredict = async (e) => {
    e.preventDefault();
    try {
      const parsedFeatures = JSON.parse(featuresJson);
      const res = await api.post('/predict', { features: parsedFeatures });
      setPredictionResult(res.data);
    } catch (err) {
      notify('error', err.response?.data?.message || 'Invalid JSON or ML service offline');
    }
  };

  if (!user) {
    return (
      <div className="min-h-screen flex items-center justify-center p-4 bg-slate-950">
        <div className="w-full max-w-md bg-slate-900 border border-slate-800 rounded-2xl p-8 shadow-xl">
          <div className="flex items-center gap-3 mb-6">
            <Cpu className="w-8 h-8 text-indigo-400" />
            <div>
              <h1 className="text-xl font-bold text-white">MLOps Pipeline 066</h1>
              <p className="text-xs text-slate-400">CI/CD Control Plane & Model Registry</p>
            </div>
          </div>

          {banner && (
            <div className={`mb-4 p-3 rounded-lg text-sm ${banner.type === 'error' ? 'bg-red-950 text-red-300 border border-red-800' : 'bg-emerald-950 text-emerald-300 border border-emerald-800'}`}>
              {banner.text}
            </div>
          )}

          <form onSubmit={handleAuth} className="space-y-4">
            <div>
              <label className="block text-xs font-medium text-slate-400 mb-1">Username</label>
              <input
                type="text"
                required
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-white focus:outline-none focus:border-indigo-500"
              />
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-400 mb-1">Password</label>
              <input
                type="password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-white focus:outline-none focus:border-indigo-500"
              />
            </div>
            <button
              type="submit"
              className="w-full py-2.5 bg-indigo-600 hover:bg-indigo-500 text-white font-semibold rounded-lg transition"
            >
              {authMode === 'login' ? 'Sign In' : 'Create Account'}
            </button>
          </form>

          <button
            onClick={() => setAuthMode(authMode === 'login' ? 'register' : 'login')}
            className="w-full mt-4 text-xs text-slate-400 hover:text-indigo-400 text-center"
          >
            {authMode === 'login' ? 'Need an account? Register' : 'Already registered? Sign In'}
          </button>
        </div>
      </div>
    );
  }

  const activeRun = runs.find((r) => r.isActive);

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100">
      {/* Top Navbar */}
      <header className="border-b border-slate-800 bg-slate-900/80 backdrop-blur sticky top-0 z-10">
        <div className="max-w-7xl mx-auto px-6 py-4 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <Cpu className="w-7 h-7 text-indigo-400" />
            <span className="font-bold text-lg">MLOps Control Plane</span>
            <span className="text-xs px-2.5 py-0.5 rounded-full bg-emerald-950 text-emerald-400 border border-emerald-800">
              API: {health}
            </span>
          </div>

          <div className="flex items-center gap-4">
            <span className="text-xs text-slate-400">
              {user.username} <span className="text-indigo-400 font-semibold">({user.role})</span>
            </span>
            <button
              onClick={handleLogout}
              className="flex items-center gap-1.5 text-xs px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300"
            >
              <LogOut className="w-3.5 h-3.5" /> Logout
            </button>
          </div>
        </div>
      </header>

      <main className="max-w-7xl mx-auto px-6 py-8">
        {banner && (
          <div className={`mb-6 p-4 rounded-xl text-sm ${banner.type === 'error' ? 'bg-red-950/80 text-red-200 border border-red-800' : 'bg-emerald-950/80 text-emerald-200 border border-emerald-800'}`}>
            {banner.text}
          </div>
        )}

        {/* Active Production Model Summary */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-4 mb-8">
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-5">
            <div className="text-xs text-slate-400 mb-1">Active Production Model</div>
            <div className="text-lg font-bold text-indigo-400 truncate">
              {activeRun?.dockerImageTag || 'baseline-v1 (Default)'}
            </div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-5">
            <div className="text-xs text-slate-400 mb-1">Production Baseline Accuracy</div>
            <div className="text-2xl font-bold text-emerald-400">
              {activeRun?.achievedAccuracy ? `${(activeRun.achievedAccuracy * 100).toFixed(2)}%` : 'N/A'}
            </div>
          </div>
          <div className="bg-slate-900 border border-slate-800 rounded-xl p-5">
            <div className="text-xs text-slate-400 mb-1">Registered Datasets / Runs</div>
            <div className="text-2xl font-bold text-white">
              {datasets.length} <span className="text-sm font-normal text-slate-400">datasets</span> · {runs.length} <span className="text-sm font-normal text-slate-400">runs</span>
            </div>
          </div>
        </div>

        {/* Navigation Tabs */}
        <div className="flex gap-2 border-b border-slate-800 mb-6">
          {[
            { id: 'pipelines', label: 'CI/CD Pipelines', icon: Activity },
            { id: 'datasets', label: 'Datasets', icon: Database },
            { id: 'predict', label: 'Live Inference', icon: Cpu },
            ...(user.role === 'ROLE_ADMIN' ? [{ id: 'admin', label: 'Admin Audit Logs', icon: ShieldCheck }] : []),
          ].map((tab) => {
            const Icon = tab.icon;
            return (
              <button
                key={tab.id}
                onClick={() => setActiveTab(tab.id)}
                className={`flex items-center gap-2 px-4 py-2.5 text-sm font-medium border-b-2 transition ${
                  activeTab === tab.id
                    ? 'border-indigo-500 text-indigo-400'
                    : 'border-transparent text-slate-400 hover:text-slate-200'
                }`}
              >
                <Icon className="w-4 h-4" /> {tab.label}
              </button>
            );
          })}
        </div>

        {/* TAB 1: PIPELINES */}
        {activeTab === 'pipelines' && (
          <div className="space-y-6">
            <form onSubmit={handleTriggerPipeline} className="bg-slate-900 border border-slate-800 rounded-xl p-6 flex flex-wrap items-end gap-4">
              <div className="flex-1 min-w-[200px]">
                <label className="block text-xs text-slate-400 mb-1">Select Dataset</label>
                <select
                  value={selectedDatasetId}
                  onChange={(e) => setSelectedDatasetId(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-sm"
                >
                  <option value="">-- Choose Dataset --</option>
                  {datasets.map((d) => (
                    <option key={d.id} value={d.id}>
                      #{d.id} — {d.name} ({d.rowCount} rows)
                    </option>
                  ))}
                </select>
              </div>
              <div className="w-44">
                <label className="block text-xs text-slate-400 mb-1">Min Accuracy Gate (0-1)</label>
                <input
                  type="number"
                  step="0.01"
                  min="0"
                  max="1"
                  value={minAccuracy}
                  onChange={(e) => setMinAccuracy(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-sm"
                />
              </div>
              <button
                type="submit"
                className="flex items-center gap-2 px-5 py-2 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-sm font-semibold"
              >
                <Play className="w-4 h-4" /> Trigger CI/CD Pipeline
              </button>
            </form>

            <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-hidden">
              <table className="w-full text-left text-sm">
                <thead className="bg-slate-800/60 text-xs text-slate-400 uppercase">
                  <tr>
                    <th className="px-4 py-3">Run ID</th>
                    <th className="px-4 py-3">Dataset</th>
                    <th className="px-4 py-3">Status</th>
                    <th className="px-4 py-3">Accuracy / Gate</th>
                    <th className="px-4 py-3">Docker Image Tag</th>
                    <th className="px-4 py-3">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800">
                  {runs.map((run) => (
                    <tr key={run.id} className="hover:bg-slate-800/30">
                      <td className="px-4 py-3 font-mono">#{run.id}</td>
                      <td className="px-4 py-3">{run.dataset?.name}</td>
                      <td className="px-4 py-3">
                        <span className={`inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-xs font-medium ${
                          run.status === 'PASSED' ? 'bg-emerald-950 text-emerald-400' :
                          run.status === 'FAILED' ? 'bg-red-950 text-red-400' :
                          'bg-amber-950 text-amber-400'
                        }`}>
                          {run.status === 'PASSED' ? <CheckCircle2 className="w-3 h-3" /> :
                           run.status === 'FAILED' ? <XCircle className="w-3 h-3" /> :
                           <Clock className="w-3 h-3" />}
                          {run.status}
                        </span>
                        {run.isActive && (
                          <span className="ml-2 text-xs px-2 py-0.5 rounded bg-indigo-950 text-indigo-300 border border-indigo-800">
                            ACTIVE
                          </span>
                        )}
                      </td>
                      <td className="px-4 py-3">
                        {run.achievedAccuracy != null ? `${(run.achievedAccuracy * 100).toFixed(2)}%` : '—'}
                        <span className="text-xs text-slate-500"> (min {(run.minAccuracyThreshold * 100).toFixed(0)}%)</span>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-slate-400">{run.dockerImageTag || '—'}</td>
                      <td className="px-4 py-3">
                        {user.role === 'ROLE_ADMIN' && !run.isActive && (run.status === 'PASSED' || run.status === 'ROLLED_BACK') && (
                          <button
                            onClick={() => handleRollback(run.id)}
                            className="flex items-center gap-1 text-xs px-2.5 py-1 rounded bg-slate-800 hover:bg-slate-700 text-amber-300"
                          >
                            <RotateCcw className="w-3 h-3" /> Rollback
                          </button>
                        )}
                      </td>
                    </tr>
                  ))}
                  {runs.length === 0 && (
                    <tr>
                      <td colSpan="6" className="px-4 py-8 text-center text-slate-500">
                        No pipeline runs yet. Upload a dataset and trigger your first CI/CD run.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {/* TAB 2: DATASETS */}
        {activeTab === 'datasets' && (
          <div className="space-y-6">
            <form onSubmit={handleUploadDataset} className="bg-slate-900 border border-slate-800 rounded-xl p-6 flex flex-wrap items-end gap-4">
              <div className="flex-1 min-w-[220px]">
                <label className="block text-xs text-slate-400 mb-1">Training Dataset (.csv, min 10 rows)</label>
                <input
                  type="file"
                  accept=".csv"
                  onChange={(e) => setFile(e.target.files[0])}
                  className="w-full text-sm text-slate-300 file:mr-4 file:py-2 file:px-4 file:rounded-lg file:border-0 file:bg-slate-800 file:text-indigo-400 hover:file:bg-slate-700"
                />
              </div>
              <div className="w-36">
                <label className="block text-xs text-slate-400 mb-1">Schema Version</label>
                <input
                  type="text"
                  value={schemaVersion}
                  onChange={(e) => setSchemaVersion(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-800 border border-slate-700 rounded-lg text-sm"
                />
              </div>
              <button
                type="submit"
                className="flex items-center gap-2 px-5 py-2 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-sm font-semibold"
              >
                <Upload className="w-4 h-4" /> Upload Dataset
              </button>
            </form>

            <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-hidden">
              <table className="w-full text-left text-sm">
                <thead className="bg-slate-800/60 text-xs text-slate-400 uppercase">
                  <tr>
                    <th className="px-4 py-3">ID</th>
                    <th className="px-4 py-3">Filename</th>
                    <th className="px-4 py-3">Rows</th>
                    <th className="px-4 py-3">Schema</th>
                    <th className="px-4 py-3">SHA-256 Checksum</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800">
                  {datasets.map((ds) => (
                    <tr key={ds.id}>
                      <td className="px-4 py-3 font-mono">#{ds.id}</td>
                      <td className="px-4 py-3 font-medium">{ds.name}</td>
                      <td className="px-4 py-3">{ds.rowCount}</td>
                      <td className="px-4 py-3">{ds.schemaVersion}</td>
                      <td className="px-4 py-3 font-mono text-xs text-slate-400">{ds.fileHash.slice(0, 20)}...</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {/* TAB 3: LIVE INFERENCE */}
        {activeTab === 'predict' && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <form onSubmit={handlePredict} className="bg-slate-900 border border-slate-800 rounded-xl p-6 space-y-4">
              <h2 className="font-semibold text-white">Model Inference Payload</h2>
              <textarea
                rows="8"
                value={featuresJson}
                onChange={(e) => setFeaturesJson(e.target.value)}
                className="w-full p-3 bg-slate-950 border border-slate-800 rounded-lg font-mono text-xs text-emerald-300"
              />
              <button
                type="submit"
                className="px-5 py-2.5 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-sm font-semibold"
              >
                Run Prediction
              </button>
            </form>

            <div className="bg-slate-900 border border-slate-800 rounded-xl p-6">
              <h2 className="font-semibold text-white mb-4">Prediction Output</h2>
              {predictionResult ? (
                <div className="space-y-3 text-sm">
                  <div className="p-4 bg-slate-950 rounded-lg border border-slate-800">
                    <div className="text-xs text-slate-400">Predicted Class</div>
                    <div className="text-2xl font-bold text-indigo-400">{String(predictionResult.prediction)}</div>
                  </div>
                  <div className="flex justify-between py-2 border-b border-slate-800">
                    <span className="text-slate-400">Confidence</span>
                    <span className="font-semibold text-emerald-400">{(predictionResult.confidence * 100).toFixed(2)}%</span>
                  </div>
                  <div className="flex justify-between py-2 border-b border-slate-800">
                    <span className="text-slate-400">Served Model Version</span>
                    <span className="font-mono text-xs">{predictionResult.modelVersion}</span>
                  </div>
                  <div className="flex justify-between py-2">
                    <span className="text-slate-400">End-to-End Latency</span>
                    <span>{predictionResult.latencyMs} ms</span>
                  </div>
                </div>
              ) : (
                <p className="text-sm text-slate-500">Submit feature JSON to test the active FastAPI model.</p>
              )}
            </div>
          </div>
        )}

        {/* TAB 4: ADMIN AUDIT LOGS */}
        {activeTab === 'admin' && (
          <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-hidden">
            <table className="w-full text-left text-sm">
              <thead className="bg-slate-800/60 text-xs text-slate-400 uppercase">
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
                  <tr key={log.id}>
                    <td className="px-4 py-3 text-xs text-slate-400">{new Date(log.timestamp).toLocaleString()}</td>
                    <td className="px-4 py-3 font-medium text-indigo-300">{log.actorUsername}</td>
                    <td className="px-4 py-3 font-mono text-xs">{log.action}</td>
                    <td className="px-4 py-3 font-mono text-xs">{log.targetId}</td>
                    <td className="px-4 py-3 text-slate-300">{log.details}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </main>
    </div>
  );
}