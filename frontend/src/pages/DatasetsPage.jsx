import React, { useEffect, useState } from 'react';
import {
  AlertTriangle, Eye, FolderPlus, GitBranch, Trash2, Upload,
} from 'lucide-react';
import api, { extractErrorMessage, parseJsonSafe, unwrapPage } from '../api';
import { Badge, EmptyState, ErrorState, LoadingState } from '../components/UiState';

const ALLOWED_EXTS = ['.csv', '.tsv', '.xlsx', '.xls', '.parquet', '.json', '.jsonl', '.txt', '.md', '.ipynb'];
const BLOCKED_MEDIA_EXTS = ['.png', '.jpg', '.jpeg', '.gif', '.bmp', '.webp', '.svg', '.mp4', '.mov', '.avi', '.mkv', '.webm', '.mp3', '.wav'];

export default function DatasetsPage({ projects, activeProjectId, onProjectCreated, onSelectProject, notify }) {
  const [datasets, setDatasets] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  // Project create form
  const [newProjName, setNewProjName] = useState('');
  const [newProjDesc, setNewProjDesc] = useState('');

  // Upload form state
  const [file, setFile] = useState(null);
  const [validationError, setValidationError] = useState('');
  const [uploading, setUploading] = useState(false);
  const [schemaVersion, setSchemaVersion] = useState('v1.0');
  const [source, setSource] = useState('');
  const [license, setLicense] = useState('');
  const [collectionDate, setCollectionDate] = useState('');
  const [units, setUnits] = useState('');
  const [missingValueRule, setMissingValueRule] = useState('drop');
  const [retentionPeriod, setRetentionPeriod] = useState('365d');
  const [piiConfirmed, setPiiConfirmed] = useState(false);

  // Preview & schema modal state
  const [previewData, setPreviewData] = useState(null);
  const [activeDataset, setActiveDataset] = useState(null);
  const [targetCol, setTargetCol] = useState('');
  const [selectedFeatures, setSelectedFeatures] = useState([]);
  const [droppedCols, setDroppedCols] = useState([]);
  const [lineage, setLineage] = useState([]);

  const loadDatasets = async () => {
    setLoading(true);
    setError('');
    try {
      const url = activeProjectId ? `/datasets?projectId=${activeProjectId}&size=50` : '/datasets?size=50';
      const res = await api.get(url);
      setDatasets(unwrapPage(res.data));
    } catch (err) {
      setError(extractErrorMessage(err, 'Failed to load datasets.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadDatasets();
  }, [activeProjectId]);

  const handleCreateProject = async (e) => {
    e.preventDefault();
    if (!newProjName.trim()) return notify('error', 'Project name is required.');
    try {
      const res = await api.post('/projects', { name: newProjName.trim(), description: newProjDesc.trim() });
      setNewProjName('');
      setNewProjDesc('');
      notify('success', `Project '${res.data.name}' created.`);
      onProjectCreated(res.data);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Could not create project.'));
    }
  };

  const handleFileChange = (f) => {
    setValidationError('');
    setFile(null);
    if (!f) return;
    const lower = f.name.toLowerCase();
    const ext = lower.includes('.') ? lower.slice(lower.lastIndexOf('.')) : '';
    if (BLOCKED_MEDIA_EXTS.includes(ext) || f.type?.startsWith('image/') || f.type?.startsWith('video/') || f.type?.startsWith('audio/')) {
      setValidationError(`Blocked media file '${f.name}'. Images, videos, and audio files are strictly rejected.`);
      return;
    }
    if (!ALLOWED_EXTS.includes(ext)) {
      setValidationError(`Unsupported format '${ext}'. Allowed: ${ALLOWED_EXTS.join(', ')}`);
      return;
    }
    setFile(f);
  };

  const handleUpload = async (e) => {
    e.preventDefault();
    if (!file) {
      setValidationError('Please select a valid dataset file first (no images/videos).');
      return;
    }
    setUploading(true);
    setValidationError('');
    const fd = new FormData();
    fd.append('file', file);
    if (activeProjectId) fd.append('projectId', String(activeProjectId));
    fd.append('schemaVersion', schemaVersion);
    if (source) fd.append('source', source);
    if (license) fd.append('license', license);
    if (collectionDate) fd.append('collectionDate', collectionDate);
    if (units) fd.append('units', units);
    fd.append('missingValueRule', missingValueRule);
    fd.append('retentionPeriod', retentionPeriod);
    fd.append('piiConfirmed', String(piiConfirmed));

    try {
      const res = await api.post('/datasets/upload', fd);
      const pii = parseJsonSafe(res.data.piiWarningJson, []);
      if (pii.length > 0) {
        notify('warning', `Dataset uploaded with ${pii.length} sensitive-column warning(s). Review schema before training.`);
      } else {
        notify('success', `Uploaded '${res.data.name}' (${res.data.rowCount} rows, ${res.data.duplicateCount} duplicate rows).`);
      }
      setFile(null);
      setSource('');
      setLicense('');
      setUnits('');
      setPiiConfirmed(false);
      loadDatasets();
    } catch (err) {
      setValidationError(extractErrorMessage(err, 'Dataset upload failed.'));
    } finally {
      setUploading(false);
    }
  };

  const openPreview = async (ds) => {
    setActiveDataset(ds);
    setTargetCol(ds.targetColumn || '');
    setSelectedFeatures(parseJsonSafe(ds.featureColumnsJson, []));
    setDroppedCols(parseJsonSafe(ds.droppedColumnsJson, []));
    setPiiConfirmed(Boolean(ds.piiConfirmed));
    try {
      const [prevRes, linRes] = await Promise.all([
        api.get(`/datasets/${ds.id}/preview`),
        api.get(`/datasets/${ds.id}/lineage`),
      ]);
      setPreviewData(prevRes.data);
      setLineage(linRes.data || []);
      if (!ds.targetColumn && prevRes.data?.suggested_target) {
        setTargetCol(prevRes.data.suggested_target);
      }
      if (parseJsonSafe(ds.featureColumnsJson, []).length === 0 && prevRes.data?.columns) {
        const allCols = prevRes.data.columns.map((c) => c.name);
        const tgt = ds.targetColumn || prevRes.data.suggested_target;
        setSelectedFeatures(allCols.filter((c) => c !== tgt));
      }
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to load dataset preview.'));
    }
  };

  const toggleFeature = (col) => {
    if (col === targetCol) return;
    if (selectedFeatures.includes(col)) {
      setSelectedFeatures(selectedFeatures.filter((c) => c !== col));
      if (!droppedCols.includes(col)) setDroppedCols([...droppedCols, col]);
    } else {
      setSelectedFeatures([...selectedFeatures, col]);
      setDroppedCols(droppedCols.filter((c) => c !== col));
    }
  };

  const saveSchemaSelection = async () => {
    if (!activeDataset) return;
    try {
      await api.put(`/datasets/${activeDataset.id}/schema-selection`, {
        targetColumn: targetCol,
        featureColumns: selectedFeatures.filter((c) => c !== targetCol),
        droppedColumns: droppedCols,
        missingValueRule: activeDataset.missingValueRule || 'drop',
        piiConfirmed,
      });
      notify('success', 'Target, feature selection, and PII confirmation saved.');
      setActiveDataset(null);
      loadDatasets();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to update schema selection.'));
    }
  };

  const handleDelete = async (id) => {
    try {
      await api.delete(`/datasets/${id}`);
      notify('success', `Deleted dataset #${id}.`);
      loadDatasets();
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to delete dataset.'));
    }
  };

  return (
    <div className="space-y-6">
      {/* Projects Bar */}
      <form onSubmit={handleCreateProject} className="bg-slate-900 border border-slate-800 rounded-xl p-4 flex flex-wrap items-end gap-3">
        <div className="min-w-[180px]">
          <label className="block text-[11px] text-slate-400 mb-1">Active Project</label>
          <select
            value={activeProjectId || ''}
            onChange={(e) => onSelectProject(e.target.value ? Number(e.target.value) : null)}
            className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
          >
            <option value="">All Accessible Projects</option>
            {projects.map((p) => (
              <option key={p.id} value={p.id}>{p.name}</option>
            ))}
          </select>
        </div>
        <div className="flex-1 min-w-[160px]">
          <label className="block text-[11px] text-slate-400 mb-1">New Project Name</label>
          <input
            value={newProjName}
            onChange={(e) => setNewProjName(e.target.value)}
            placeholder="e.g. Churn Prediction"
            className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
          />
        </div>
        <div className="flex-1 min-w-[180px]">
          <label className="block text-[11px] text-slate-400 mb-1">Description</label>
          <input
            value={newProjDesc}
            onChange={(e) => setNewProjDesc(e.target.value)}
            placeholder="Optional description"
            className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
          />
        </div>
        <button type="submit" className="flex items-center gap-1.5 px-3.5 py-2 bg-slate-800 hover:bg-slate-700 border border-slate-700 rounded-lg text-xs font-medium">
          <FolderPlus className="w-3.5 h-3.5 text-indigo-400" /> Create Project
        </button>
      </form>

      {/* Multi-Format Upload + Provenance Form */}
      <form onSubmit={handleUpload} className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h2 className="text-sm font-semibold text-white">Upload Multi-Format Dataset</h2>
            <p className="text-[11px] text-slate-400">
              Accepted: <span className="font-mono text-indigo-300">.csv .tsv .xlsx .xls .parquet .json .jsonl .txt .md .ipynb</span> — images & videos strictly rejected.
            </p>
          </div>
        </div>

        {validationError && (
          <div className="p-3 rounded-lg bg-red-950/70 border border-red-800 text-xs text-red-200 flex items-center gap-2">
            <AlertTriangle className="w-4 h-4 text-red-400 shrink-0" />
            <span>{validationError}</span>
          </div>
        )}

        <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
          <div className="md:col-span-2">
            <label className="block text-[11px] text-slate-400 mb-1">Dataset File *</label>
            <input
              type="file"
              accept={ALLOWED_EXTS.join(',')}
              onChange={(e) => handleFileChange(e.target.files?.[0])}
              className="w-full text-xs text-slate-300 file:mr-3 file:py-1.5 file:px-3 file:rounded-lg file:border-0 file:bg-slate-800 file:text-indigo-300 hover:file:bg-slate-700"
            />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Schema Version</label>
            <input value={schemaVersion} onChange={(e) => setSchemaVersion(e.target.value)} className="w-full px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Missing Value Rule</label>
            <select value={missingValueRule} onChange={(e) => setMissingValueRule(e.target.value)} className="w-full px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs">
              <option value="drop">drop</option>
              <option value="mean">mean</option>
              <option value="median">median</option>
              <option value="mode">mode</option>
            </select>
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Source</label>
            <input value={source} onChange={(e) => setSource(e.target.value)} placeholder="e.g. Internal CRM" className="w-full px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">License</label>
            <input value={license} onChange={(e) => setLicense(e.target.value)} placeholder="e.g. MIT / Proprietary" className="w-full px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Collection Date</label>
            <input type="date" value={collectionDate} onChange={(e) => setCollectionDate(e.target.value)} className="w-full px-3 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
          </div>
          <div>
            <label className="block text-[11px] text-slate-400 mb-1">Units / Retention</label>
            <div className="flex gap-2">
              <input value={units} onChange={(e) => setUnits(e.target.value)} placeholder="USD, cm" className="w-1/2 px-2.5 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
              <input value={retentionPeriod} onChange={(e) => setRetentionPeriod(e.target.value)} placeholder="365d" className="w-1/2 px-2.5 py-1.5 bg-slate-950 border border-slate-700 rounded-lg text-xs" />
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <label className="flex items-center gap-2 text-xs text-slate-400 cursor-pointer">
            <input type="checkbox" checked={piiConfirmed} onChange={(e) => setPiiConfirmed(e.target.checked)} className="accent-indigo-500" />
            I confirm this dataset has been reviewed/de-identified for sensitive/PII data.
          </label>
          <button
            type="submit"
            disabled={uploading}
            className="flex items-center gap-2 px-4 py-2 bg-indigo-600 hover:bg-indigo-500 disabled:opacity-60 rounded-lg text-xs font-semibold"
          >
            <Upload className="w-3.5 h-3.5" /> {uploading ? 'Uploading & Inspecting...' : 'Upload Dataset'}
          </button>
        </div>
      </form>

      {/* Dataset List */}
      {loading ? (
        <LoadingState message="Loading datasets..." />
      ) : error ? (
        <ErrorState message={error} onRetry={loadDatasets} />
      ) : datasets.length === 0 ? (
        <EmptyState
          title="No datasets uploaded yet"
          description="Upload a CSV, TSV, Excel, Parquet, JSON/JSONL, TXT/MD, or safe .ipynb file to inspect schema and train models."
        />
      ) : (
        <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-800/60 text-slate-400 uppercase">
              <tr>
                <th className="px-4 py-3">ID / Name</th>
                <th className="px-4 py-3">Format</th>
                <th className="px-4 py-3">Rows / Dups</th>
                <th className="px-4 py-3">Task / Target</th>
                <th className="px-4 py-3">Provenance</th>
                <th className="px-4 py-3">Flags</th>
                <th className="px-4 py-3">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800">
              {datasets.map((ds) => {
                const pii = parseJsonSafe(ds.piiWarningJson, []);
                return (
                  <tr key={ds.id} className="hover:bg-slate-800/30">
                    <td className="px-4 py-3">
                      <div className="font-medium text-white">#{ds.id} — {ds.name}</div>
                      <div className="font-mono text-[10px] text-slate-500 mt-0.5">
                        sha256: {ds.fileHash?.slice(0, 16)}...
                        {ds.parentDatasetId && <span className="ml-2 text-purple-400">← parent #{ds.parentDatasetId}</span>}
                      </div>
                    </td>
                    <td className="px-4 py-3"><Badge tone="indigo">{ds.datasetFormat?.toUpperCase()}</Badge></td>
                    <td className="px-4 py-3">
                      <span className="text-white font-medium">{ds.rowCount}</span> rows
                      <div className="text-[10px] text-slate-500">{ds.duplicateCount || 0} duplicates</div>
                    </td>
                    <td className="px-4 py-3">
                      <Badge tone="slate">{ds.taskType || 'CLASSIFICATION'}</Badge>
                      <div className="text-[10px] text-slate-400 mt-1">target: <span className="font-mono text-emerald-300">{ds.targetColumn || '—'}</span></div>
                    </td>
                    <td className="px-4 py-3 text-[11px] text-slate-400">
                      <div>{ds.source || '—'} {ds.license ? `(${ds.license})` : ''}</div>
                      <div className="text-[10px] text-slate-500">missing: {ds.missingValueRule} · ret: {ds.retentionPeriod}</div>
                    </td>
                    <td className="px-4 py-3 space-y-1">
                      {pii.length > 0 && (
                        <Badge tone={ds.piiConfirmed ? 'amber' : 'red'}>
                          <AlertTriangle className="w-3 h-3" /> {pii.length} PII {ds.piiConfirmed ? '(ack)' : ''}
                        </Badge>
                      )}
                      {ds.parentDatasetId && <Badge tone="purple"><GitBranch className="w-3 h-3" /> Feedback v{ds.version}</Badge>}
                    </td>
                    <td className="px-4 py-3 flex gap-1.5">
                      <button onClick={() => openPreview(ds)} className="px-2.5 py-1 rounded bg-slate-800 hover:bg-slate-700 text-indigo-300 flex items-center gap-1">
                        <Eye className="w-3 h-3" /> Inspect
                      </button>
                      <button onClick={() => handleDelete(ds.id)} className="p-1.5 rounded bg-slate-800 hover:bg-red-900/60 text-slate-400 hover:text-red-300" title="Delete dataset">
                        <Trash2 className="w-3 h-3" />
                      </button>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {/* Inspect / Schema Selection Drawer */}
      {activeDataset && previewData && (
        <div className="bg-slate-900 border border-indigo-800/70 rounded-xl p-5 space-y-4">
          <div className="flex items-start justify-between gap-4">
            <div>
              <h3 className="text-sm font-bold text-white">Inspect & Configure Columns — #{activeDataset.id} {activeDataset.name}</h3>
              <p className="text-xs text-slate-400">
                Detected task: <span className="text-indigo-300 font-medium">{previewData.task_type}</span> · Rows: {previewData.row_count} · Duplicate rows: {previewData.duplicate_count}
              </p>
            </div>
            <button onClick={() => setActiveDataset(null)} className="text-xs px-2.5 py-1 rounded bg-slate-800 text-slate-300">Close</button>
          </div>

          {lineage.length > 1 && (
            <div className="p-3 rounded-lg bg-slate-950 border border-slate-800 text-xs flex flex-wrap items-center gap-2">
              <GitBranch className="w-3.5 h-3.5 text-purple-400" />
              <span className="text-slate-400">Lineage:</span>
              {lineage.map((node, idx) => (
                <React.Fragment key={node.id}>
                  <Badge tone={node.id === activeDataset.id ? 'purple' : 'slate'}>#{node.id} v{node.version}</Badge>
                  {idx < lineage.length - 1 && <span className="text-slate-600">→</span>}
                </React.Fragment>
              ))}
            </div>
          )}

          {previewData.pii_warnings?.length > 0 && (
            <div className="p-3 rounded-lg bg-amber-950/60 border border-amber-800 text-xs text-amber-200 space-y-1">
              <div className="font-semibold flex items-center gap-1.5"><AlertTriangle className="w-4 h-4" /> Sensitive / PII Column Warnings</div>
              {previewData.pii_warnings.map((w, i) => (
                <div key={i}>• <span className="font-mono">{w.column}</span> ({w.category}): {w.reason}</div>
              ))}
              <label className="flex items-center gap-2 mt-2 text-amber-100 cursor-pointer">
                <input type="checkbox" checked={piiConfirmed} onChange={(e) => setPiiConfirmed(e.target.checked)} className="accent-amber-500" />
                I confirm sensitive columns have been dropped or de-identified before training.
              </label>
            </div>
          )}

          {/* Column Selection */}
          {previewData.columns?.length > 0 && (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              <div>
                <label className="block text-[11px] text-slate-400 mb-1">Target Column (Label / Value to Predict)</label>
                <select
                  value={targetCol}
                  onChange={(e) => {
                    setTargetCol(e.target.value);
                    setSelectedFeatures(selectedFeatures.filter((c) => c !== e.target.value));
                  }}
                  className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
                >
                  {previewData.columns.map((c) => (
                    <option key={c.name} value={c.name}>{c.name} ({c.logical_type}, {c.unique_count} unique)</option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block text-[11px] text-slate-400 mb-1">Feature Columns (uncheck IDs or sensitive fields to drop)</label>
                <div className="flex flex-wrap gap-1.5 max-h-28 overflow-y-auto p-2 bg-slate-950 border border-slate-800 rounded-lg">
                  {previewData.columns.filter((c) => c.name !== targetCol).map((c) => {
                    const active = selectedFeatures.includes(c.name);
                    return (
                      <button
                        type="button"
                        key={c.name}
                        onClick={() => toggleFeature(c.name)}
                        className={`px-2 py-1 rounded text-[11px] border ${
                          active ? 'bg-indigo-950 border-indigo-700 text-indigo-200' : 'bg-slate-900 border-slate-800 text-slate-500 line-through'
                        }`}
                      >
                        {c.name}
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
          )}

          {/* Data Preview Table */}
          {previewData.preview?.length > 0 && (
            <div className="overflow-x-auto max-h-56 border border-slate-800 rounded-lg">
              <table className="w-full text-left text-[11px]">
                <thead className="bg-slate-800 text-slate-300 sticky top-0">
                  <tr>
                    {Object.keys(previewData.preview[0]).map((col) => (
                      <th key={col} className="px-2.5 py-2 font-mono whitespace-nowrap">{col}</th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-800 bg-slate-950">
                  {previewData.preview.slice(0, 8).map((row, idx) => (
                    <tr key={idx}>
                      {Object.keys(previewData.preview[0]).map((col) => (
                        <td key={col} className="px-2.5 py-1.5 text-slate-300 whitespace-nowrap max-w-[200px] truncate">
                          {row[col] === null || row[col] === undefined ? <span className="text-slate-600">null</span> : String(row[col])}
                        </td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          <div className="flex justify-end">
            <button onClick={saveSchemaSelection} className="px-4 py-2 bg-indigo-600 hover:bg-indigo-500 rounded-lg text-xs font-semibold">
              Save Column Selection
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
