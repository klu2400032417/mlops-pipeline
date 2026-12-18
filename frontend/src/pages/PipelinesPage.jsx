import { useEffect, useState } from 'react';
import {
  AlertTriangle, CheckCircle2, Clock, Play, RefreshCw, RotateCcw, Upload, XCircle,
} from 'lucide-react';
import api, { extractErrorMessage, parseJsonSafe, unwrapPage } from '../api';
import { Badge, EmptyState, ErrorState, LoadingState } from '../components/UiState';

const ALGORITHMS_BY_TASK = {
  CLASSIFICATION: [
    { id: 'RandomForestClassifier', label: 'RandomForestClassifier' },
    { id: 'LogisticRegression', label: 'LogisticRegression' },
    { id: 'GradientBoostingClassifier', label: 'GradientBoostingClassifier' },
  ],
  REGRESSION: [
    { id: 'RandomForestRegressor', label: 'RandomForestRegressor' },
    { id: 'LinearRegression', label: 'LinearRegression' },
    { id: 'GradientBoostingRegressor', label: 'GradientBoostingRegressor' },
  ],
  TEXT_CLASSIFICATION: [
    { id: 'TfidfLogisticRegression', label: 'TF-IDF + LogisticRegression' },
    { id: 'TfidfMultinomialNB', label: 'TF-IDF + MultinomialNB' },
  ],
};

export default function PipelinesPage({ user, activeProjectId, onGoToDatasets, notify }) {
  const [mode, setMode] = useState('train'); // 'train' | 'byom'
  const [datasets, setDatasets] = useState([]);
  const [runs, setRuns] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  // Mode A: Platform training state
  const [selectedDatasetId, setSelectedDatasetId] = useState('');
  const [algorithm, setAlgorithm] = useState('RandomForestClassifier');
  const [targetColumn, setTargetColumn] = useState('');
  const [minThreshold, setMinThreshold] = useState('0.75');
  const [dispatchMode, setDispatchMode] = useState('LOCAL_ML_SERVICE');
  const [running, setRunning] = useState(false);

  // Mode B: BYOM state
  const [modelFile, setModelFile] = useState(null);
  const [metadataFile, setMetadataFile] = useState(null);
  const [metadataJson, setMetadataJson] = useState(JSON.stringify({
    task_type: 'CLASSIFICATION',
    feature_names: ['feature_1', 'feature_2'],
    feature_types: { feature_1: 'numeric', feature_2: 'numeric' },
    target_classes: ['0', '1'],
    metrics: { accuracy: 0.0 },
  }, null, 2));
  const [byomName, setByomName] = useState('');
  const [byomAlgo, setByomAlgo] = useState('');
  const [securityAck, setSecurityAck] = useState(false);
  const [uploadingByom, setUploadingByom] = useState(false);

  const loadData = async () => {
    setLoading(true);
    setError('');
    try {
      const dsUrl = activeProjectId ? `/datasets?projectId=${activeProjectId}&size=50` : '/datasets?size=50';
      const runUrl = activeProjectId ? `/pipelines?projectId=${activeProjectId}&size=50` : '/pipelines?size=50';
      const [dsRes, runRes] = await Promise.all([api.get(dsUrl), api.get(runUrl)]);
      const dsList = unwrapPage(dsRes.data);
      setDatasets(dsList);
      setRuns(unwrapPage(runRes.data));
      if (dsList.length > 0 && !selectedDatasetId) {
        setSelectedDatasetId(String(dsList[0].id));
        const t = dsList[0].taskType || 'CLASSIFICATION';
        setAlgorithm(ALGORITHMS_BY_TASK[t]?.[0]?.id || 'RandomForestClassifier');
        setTargetColumn(dsList[0].targetColumn || '');
      }
    } catch (err) {
      setError(extractErrorMessage(err, 'Failed to load training pipelines.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, [activeProjectId]);

  const selectedDataset = datasets.find((d) => String(d.id) === String(selectedDatasetId));
  const currentTaskType = selectedDataset?.taskType || 'CLASSIFICATION';
  const availableAlgos = ALGORITHMS_BY_TASK[currentTaskType] || ALGORITHMS_BY_TASK.CLASSIFICATION;

  const handleDatasetSelect = (val) => {
    setSelectedDatasetId(val);
    const ds = datasets.find((d) => String(d.id) === String(val));
    if (ds) {
      const task = ds.taskType || 'CLASSIFICATION';
      setAlgorithm(ALGORITHMS_BY_TASK[task]?.[0]?.id || 'RandomForestClassifier');
      setTargetColumn(ds.targetColumn || '');
    }
  };

  const handleTrigger = async (e) => {
    e.preventDefault();
    if (!selectedDatasetId) return notify('error', 'Select a dataset first.');
    setRunning(true);
    try {
      const res = await api.post('/pipelines/trigger', {
        datasetId: Number(selectedDatasetId),
        minAccuracyThreshold: parseFloat(minThreshold),
        algorithm,
        taskType: currentTaskType,
        targetColumn: targetColumn || undefined,
        dispatchMode,
      });
      if (res.data.status === 'FAILED') {
        notify('warning', `Pipeline #${res.data.id} failed quality gate: ${res.data.failureReason}`);
      } else {
        notify('success', `Pipeline #${res.data.id} (${res.data.status}) completed successfully!`);
      }
      loadData();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to trigger training pipeline.'));
    } finally {
      setRunning(false);
    }
  };

  const handleRetrainFromFeedback = async (datasetId) => {
    try {
      const res = await api.post(`/datasets/${datasetId}/retrain-from-feedback`, {
        minAccuracyThreshold: parseFloat(minThreshold) || 0.7,
        algorithm,
        dispatchMode,
      });
      notify('success', `Merged ${res.data.mergedFeedbackCount} verified feedback entries into Dataset #${res.data.mergedDataset.id} and triggered retraining!`);
      loadData();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'No verified feedback available or retrain failed.'));
    }
  };

  const handleByomUpload = async (e) => {
    e.preventDefault();
    if (!modelFile) return notify('error', 'Please select a .onnx, .joblib, or .pkl model file.');
    const ext = modelFile.name.toLowerCase().slice(modelFile.name.lastIndexOf('.'));
    if ((ext === '.joblib' || ext === '.pkl') && !securityAck) {
      return notify('error', 'Please acknowledge the security warning for .joblib/.pkl model artifacts.');
    }
    setUploadingByom(true);
    const fd = new FormData();
    fd.append('modelFile', modelFile);
    if (metadataFile) {
      fd.append('metadataFile', metadataFile);
    } else {
      fd.append('metadataJson', metadataJson);
    }
    if (activeProjectId) fd.append('projectId', String(activeProjectId));
    if (byomName) fd.append('name', byomName);
    if (byomAlgo) fd.append('algorithm', byomAlgo);
    fd.append('securityWarningAccepted', String(securityAck));

    try {
      const res = await api.post('/models/upload', fd);
      notify('success', `Custom model '${res.data.name}' (v${res.data.version}) passed isolated validation and is awaiting review!`);
      setModelFile(null);
      setMetadataFile(null);
      setByomName('');
      setSecurityAck(false);
      loadData();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Custom model upload failed validation.'));
    } finally {
      setUploadingByom(false);
    }
  };

  const handleRollback = async (runId) => {
    try {
      await api.post(`/admin/rollback/${runId}`);
      notify('success', `Rolled back to pipeline run #${runId}.`);
      loadData();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Rollback failed.'));
    }
  };

  const byomIsPickle = modelFile && (modelFile.name.toLowerCase().endsWith('.joblib') || modelFile.name.toLowerCase().endsWith('.pkl'));

  return (
    <div className="space-y-6">
      {/* Mode switcher */}
      <div className="flex gap-2">
        <button
          onClick={() => setMode('train')}
          className={`px-4 py-2 rounded-lg text-xs font-semibold border transition ${
            mode === 'train' ? 'bg-indigo-600 border-indigo-500 text-white' : 'bg-slate-900 border-slate-800 text-slate-400 hover:text-white'
          }`}
        >
          Mode A: Adaptive Platform Training
        </button>
        <button
          onClick={() => setMode('byom')}
          className={`px-4 py-2 rounded-lg text-xs font-semibold border transition ${
            mode === 'byom' ? 'bg-purple-600 border-purple-500 text-white' : 'bg-slate-900 border-slate-800 text-slate-400 hover:text-white'
          }`}
        >
          Mode B: Upload Custom Model (BYOM)
        </button>
      </div>

      {mode === 'train' ? (
        <form onSubmit={handleTrigger} className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
          <div className="grid grid-cols-1 md:grid-cols-5 gap-3 items-end">
            <div className="md:col-span-2">
              <div className="flex items-center justify-between mb-1">
                <label className="block text-[11px] text-slate-400">Dataset</label>
                {onGoToDatasets && (
                  <button
                    type="button"
                    onClick={onGoToDatasets}
                    className="text-[11px] text-indigo-400 hover:text-indigo-300 flex items-center gap-1 font-medium"
                  >
                    <Upload className="w-3 h-3" /> Upload New Dataset
                  </button>
                )}
              </div>
              <select
                value={selectedDatasetId}
                onChange={(e) => handleDatasetSelect(e.target.value)}
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
              >
                <option value="">{datasets.length === 0 ? '-- No datasets uploaded yet (click Upload New Dataset) --' : '-- Choose Dataset --'}</option>
                {datasets.map((d) => (
                  <option key={d.id} value={d.id}>
                    #{d.id} — {d.name} ({d.taskType}, {d.rowCount} rows)
                  </option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Algorithm ({currentTaskType})</label>
              <select
                value={algorithm}
                onChange={(e) => setAlgorithm(e.target.value)}
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
              >
                {availableAlgos.map((a) => (
                  <option key={a.id} value={a.id}>{a.label}</option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Target Column</label>
              <input
                value={targetColumn}
                onChange={(e) => setTargetColumn(e.target.value)}
                placeholder="Auto from schema"
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1" title="Minimum model score required to pass the quality gate (Accuracy for classification/text, R² for regression).">
                Min Gate Threshold (0–1)
              </label>
              <input
                type="number"
                step="0.01"
                min="0"
                max="1"
                value={minThreshold}
                onChange={(e) => setMinThreshold(e.target.value)}
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
              />
              <p className="text-[10px] text-slate-500 mt-1">
                Min {currentTaskType === 'REGRESSION' ? 'R²' : 'accuracy'} (0.75 = 75%) to pass
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2 text-xs text-slate-400">
              <span>Execution Mode:</span>
              <select
                value={dispatchMode}
                onChange={(e) => setDispatchMode(e.target.value)}
                className="px-2.5 py-1 bg-slate-950 border border-slate-700 rounded text-xs text-slate-200"
              >
                <option value="LOCAL_ML_SERVICE">Local ML Service (Instant + Registry)</option>
                <option value="GITHUB_ACTIONS">GitHub Actions CI/CD (Docker + Trivy)</option>
              </select>
            </div>
            <div className="flex gap-2">
              {selectedDatasetId && (
                <button
                  type="button"
                  onClick={() => handleRetrainFromFeedback(selectedDatasetId)}
                  className="flex items-center gap-1.5 px-3.5 py-2 bg-purple-950 hover:bg-purple-900 border border-purple-700 text-purple-200 rounded-lg text-xs font-semibold"
                >
                  <RefreshCw className="w-3.5 h-3.5" /> Retrain Using Corrected Feedback
                </button>
              )}
              <button
                type="submit"
                disabled={running || !selectedDatasetId}
                className="flex items-center gap-1.5 px-4 py-2 bg-indigo-600 hover:bg-indigo-500 disabled:opacity-60 rounded-lg text-xs font-semibold"
              >
                <Play className="w-3.5 h-3.5" /> {running ? 'Training...' : 'Run Training Pipeline'}
              </button>
            </div>
          </div>
        </form>
      ) : (
        <form onSubmit={handleByomUpload} className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
          <p className="text-xs text-slate-400">
            Prefer safe, portable <span className="font-mono text-emerald-300">.onnx</span> models. Uploaded artifacts run through an isolated, secret-stripped subprocess smoke test before entering Reviewer Approval.
          </p>
          <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Model Artifact (.onnx, .joblib, .pkl) *</label>
              <input
                type="file"
                accept=".onnx,.joblib,.pkl"
                onChange={(e) => setModelFile(e.target.files?.[0] || null)}
                className="w-full text-xs text-slate-300 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-slate-800 file:text-purple-300"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Optional metadata.json File</label>
              <input
                type="file"
                accept=".json"
                onChange={(e) => setMetadataFile(e.target.files?.[0] || null)}
                className="w-full text-xs text-slate-300 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-slate-800 file:text-indigo-300"
              />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Model Display Name</label>
              <input value={byomName} onChange={(e) => setByomName(e.target.value)} placeholder="e.g. Custom XGBoost ONNX" className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
            </div>
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Algorithm Label</label>
              <input value={byomAlgo} onChange={(e) => setByomAlgo(e.target.value)} placeholder="e.g. ONNX MLP" className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
            </div>
          </div>

          {!metadataFile && (
            <div>
              <label className="block text-[11px] text-slate-400 mb-1">Inline metadata.json Schema (required if file not attached)</label>
              <textarea
                rows="6"
                value={metadataJson}
                onChange={(e) => setMetadataJson(e.target.value)}
                className="w-full p-3 bg-slate-950 border border-slate-700 rounded-lg font-mono text-xs text-emerald-300"
              />
            </div>
          )}

          {byomIsPickle && (
            <div className="p-3 rounded-lg bg-amber-950/70 border border-amber-800 text-xs text-amber-200 space-y-2">
              <div className="flex items-center gap-1.5 font-semibold"><AlertTriangle className="w-4 h-4" /> Security Warning for .joblib / .pkl</div>
              <p>Python pickle/joblib files can execute arbitrary code when loaded if tampered with. Only upload trusted artifacts; prefer .onnx for portable production deployments.</p>
              <label className="flex items-center gap-2 cursor-pointer">
                <input type="checkbox" checked={securityAck} onChange={(e) => setSecurityAck(e.target.checked)} className="accent-amber-500" />
                I acknowledge the security risk and confirm this artifact is from a trusted source.
              </label>
            </div>
          )}

          <div className="flex justify-end">
            <button type="submit" disabled={uploadingByom} className="flex items-center gap-2 px-4 py-2 bg-purple-600 hover:bg-purple-500 disabled:opacity-60 rounded-lg text-xs font-semibold">
              <Upload className="w-3.5 h-3.5" /> {uploadingByom ? 'Validating in Isolation...' : 'Validate & Upload Custom Model'}
            </button>
          </div>
        </form>
      )}

      {/* Pipeline Runs History */}
      {loading ? (
        <LoadingState message="Loading pipeline run history..." />
      ) : error ? (
        <ErrorState message={error} onRetry={loadData} />
      ) : runs.length === 0 ? (
        <EmptyState title="No pipeline runs yet" description="Select a dataset above and trigger your first training run." />
      ) : (
        <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-800/60 text-slate-400 uppercase">
              <tr>
                <th className="px-4 py-3">Run</th>
                <th className="px-4 py-3">Dataset / Algo</th>
                <th className="px-4 py-3">Status</th>
                <th className="px-4 py-3">Score vs Gate</th>
                <th className="px-4 py-3">Mode / Tag</th>
                <th className="px-4 py-3">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800">
              {runs.map((run) => {
                const metrics = parseJsonSafe(run.metricsJson, {});
                return (
                  <tr key={run.id} className="hover:bg-slate-800/30">
                    <td className="px-4 py-3 font-mono">#{run.id}</td>
                    <td className="px-4 py-3">
                      <div className="text-white font-medium">{run.dataset?.name || '—'}</div>
                      <div className="text-[10px] text-slate-400">{run.algorithm || 'RandomForestClassifier'} · {run.taskType || 'CLASSIFICATION'}</div>
                    </td>
                    <td className="px-4 py-3">
                      <Badge tone={run.status === 'PASSED' ? 'emerald' : run.status === 'FAILED' ? 'red' : 'amber'}>
                        {run.status === 'PASSED' ? <CheckCircle2 className="w-3 h-3" /> :
                         run.status === 'FAILED' ? <XCircle className="w-3 h-3" /> :
                         <Clock className="w-3 h-3" />}
                        {run.status}
                      </Badge>
                      {run.isActive && <span className="ml-1.5"><Badge tone="indigo">ACTIVE</Badge></span>}
                    </td>
                    <td className="px-4 py-3">
                      <span className="text-white font-medium">
                        {run.achievedAccuracy != null ? run.achievedAccuracy.toFixed(4) : '—'}
                      </span>
                      <span className="text-slate-500"> / gate {run.minAccuracyThreshold}</span>
                      {metrics?.f1 != null && <div className="text-[10px] text-slate-400">F1: {metrics.f1} · P: {metrics.precision} · R: {metrics.recall}</div>}
                      {metrics?.rmse != null && <div className="text-[10px] text-slate-400">RMSE: {metrics.rmse} · MAE: {metrics.mae}</div>}
                      {run.failureReason && <div className="text-[10px] text-red-400 max-w-xs truncate">{run.failureReason}</div>}
                    </td>
                    <td className="px-4 py-3">
                      <Badge tone="slate">{run.dispatchMode || 'GITHUB_ACTIONS'}</Badge>
                      <div className="font-mono text-[10px] text-slate-500 mt-0.5">{run.dockerImageTag || '—'}</div>
                    </td>
                    <td className="px-4 py-3">
                      {user.role === 'ROLE_ADMIN' && !run.isActive && (run.status === 'PASSED' || run.status === 'ROLLED_BACK') && (
                        <button onClick={() => handleRollback(run.id)} className="flex items-center gap-1 px-2.5 py-1 rounded bg-slate-800 hover:bg-slate-700 text-amber-300">
                          <RotateCcw className="w-3 h-3" /> Rollback
                        </button>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
