import React, { useEffect, useState } from 'react';
import { AlertTriangle, BarChart3, Code2, FormInput, MessageSquarePlus, Play } from 'lucide-react';
import api, { extractErrorMessage, unwrapPage } from '../api';
import { Badge, EmptyState, ErrorState, LoadingState } from '../components/UiState';

export default function InferencePage({ activeProjectId, notify }) {
  const [models, setModels] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const [selectedModelId, setSelectedModelId] = useState('');
  const [schema, setSchema] = useState(null);
  const [inputMode, setInputMode] = useState('form'); // 'form' | 'json'
  const [formValues, setFormValues] = useState({});
  const [rawJson, setRawJson] = useState('{}');
  const [predicting, setPredicting] = useState(false);
  const [result, setResult] = useState(null);

  // Feedback / human override state
  const [showFeedback, setShowFeedback] = useState(false);
  const [correctedLabel, setCorrectedLabel] = useState('');
  const [feedbackNotes, setFeedbackNotes] = useState('');
  const [verifyImmediately, setVerifyImmediately] = useState(true);

  const loadModels = async () => {
    setLoading(true);
    setError('');
    try {
      const url = activeProjectId ? `/models?projectId=${activeProjectId}&size=50` : '/models?size=50';
      const res = await api.get(url);
      const list = unwrapPage(res.data);
      setModels(list);
      if (list.length > 0 && !selectedModelId) {
        const preferred = list.find((m) => m.isActive) || list[0];
        setSelectedModelId(String(preferred.id));
      }
    } catch (err) {
      setError(extractErrorMessage(err, 'Failed to load models for inference.'));
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadModels();
  }, [activeProjectId]);

  useEffect(() => {
    if (!selectedModelId) {
      setSchema(null);
      return;
    }
    const fetchSchema = async () => {
      try {
        const res = await api.get(`/models/${selectedModelId}/schema`);
        setSchema(res.data);
        const init = {};
        const types = res.data.feature_types || {};
        const cats = res.data.categorical_options || {};
        (res.data.feature_names || []).forEach((col) => {
          if (types[col] === 'categorical') init[col] = cats[col]?.[0] ?? '';
          else if (types[col] === 'text') init[col] = '';
          else init[col] = '0';
        });
        setFormValues(init);
        setRawJson(JSON.stringify(init, null, 2));
        setResult(null);
        setShowFeedback(false);
      } catch (err) {
        notify('error', extractErrorMessage(err, 'Failed to fetch model input schema.'));
      }
    };
    fetchSchema();
  }, [selectedModelId]);

  const updateFormField = (col, val) => {
    const next = { ...formValues, [col]: val };
    setFormValues(next);
    setRawJson(JSON.stringify(next, null, 2));
  };

  const handlePredict = async (e) => {
    e.preventDefault();
    if (!selectedModelId) return notify('error', 'Select a model first.');
    let payloadFeatures;
    try {
      if (inputMode === 'json') {
        payloadFeatures = JSON.parse(rawJson);
      } else {
        payloadFeatures = {};
        const types = schema?.feature_types || {};
        Object.entries(formValues).forEach(([k, v]) => {
          payloadFeatures[k] = types[k] === 'numeric' ? Number(v) : v;
        });
      }
    } catch {
      return notify('error', 'Invalid JSON payload.');
    }

    setPredicting(true);
    try {
      const res = await api.post(`/models/${selectedModelId}/predict`, { features: payloadFeatures });
      setResult(res.data);
      setShowFeedback(false);
      setCorrectedLabel('');
      setFeedbackNotes('');
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Prediction request failed.'));
    } finally {
      setPredicting(false);
    }
  };

  const handleSubmitFeedback = async (e) => {
    e.preventDefault();
    if (!result?.predictionId || !correctedLabel.trim()) {
      return notify('error', 'Enter a corrected label/value.');
    }
    try {
      const fbRes = await api.post(`/predictions/${result.predictionId}/feedback`, {
        correctedLabel: correctedLabel.trim(),
        notes: feedbackNotes.trim(),
      });
      if (verifyImmediately) {
        await api.put(`/feedback/${fbRes.data.id}/verify`, { verified: true });
      }
      notify('success', verifyImmediately ? 'Feedback logged & verified for retraining!' : 'Feedback override logged.');
      setShowFeedback(false);
    } catch (err) {
      notify('error', extractErrorMessage(err, 'Failed to log feedback.'));
    }
  };

  if (loading) return <LoadingState message="Loading available models..." />;
  if (error) return <ErrorState message={error} onRetry={loadModels} />;
  if (models.length === 0) {
    return (
      <EmptyState
        title="No models available for inference"
        description="Train a model on the Training & Pipelines tab or upload a custom BYOM model first."
      />
    );
  }

  const contributions = result?.explanations?.contributions || [];
  const maxAbs = Math.max(...contributions.map((c) => Math.abs(c.contribution || 0)), 0.0001);

  return (
    <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
      {/* Left: Dynamic Schema-Driven Form */}
      <form onSubmit={handlePredict} className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <div>
          <label className="block text-[11px] text-slate-400 mb-1">Select Model</label>
          <select
            value={selectedModelId}
            onChange={(e) => setSelectedModelId(e.target.value)}
            className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
          >
            {models.map((m) => (
              <option key={m.id} value={m.id}>
                #{m.id} {m.name} (v{m.version}) — {m.originType === 'USER_UPLOADED' ? 'User Uploaded' : 'Trained on Platform'} {m.isActive ? '★ ACTIVE' : ''}
              </option>
            ))}
          </select>
        </div>

        <div className="flex items-center justify-between">
          <div className="flex gap-1.5">
            <button
              type="button"
              onClick={() => setInputMode('form')}
              className={`px-3 py-1.5 rounded-lg text-xs flex items-center gap-1 border ${inputMode === 'form' ? 'bg-indigo-950 border-indigo-700 text-indigo-300' : 'bg-slate-950 border-slate-800 text-slate-400'}`}
            >
              <FormInput className="w-3.5 h-3.5" /> Schema Form
            </button>
            <button
              type="button"
              onClick={() => setInputMode('json')}
              className={`px-3 py-1.5 rounded-lg text-xs flex items-center gap-1 border ${inputMode === 'json' ? 'bg-indigo-950 border-indigo-700 text-indigo-300' : 'bg-slate-950 border-slate-800 text-slate-400'}`}
            >
              <Code2 className="w-3.5 h-3.5" /> Raw JSON
            </button>
          </div>
          {schema && <Badge tone={schema.origin_type === 'USER_UPLOADED' ? 'purple' : 'indigo'}>{schema.task_type}</Badge>}
        </div>

        {inputMode === 'form' && schema ? (
          <div className="space-y-3 max-h-[380px] overflow-y-auto pr-1">
            {(schema.feature_names || []).map((col) => {
              const ftype = schema.feature_types?.[col] || 'numeric';
              const options = schema.categorical_options?.[col] || [];
              return (
                <div key={col}>
                  <label className="block text-[11px] text-slate-400 mb-1 font-mono">
                    {col} <span className="text-slate-600">({ftype})</span>
                  </label>
                  {ftype === 'categorical' && options.length > 0 ? (
                    <select
                      value={formValues[col] ?? ''}
                      onChange={(e) => updateFormField(col, e.target.value)}
                      className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
                    >
                      {options.map((opt) => (
                        <option key={opt} value={opt}>{opt}</option>
                      ))}
                    </select>
                  ) : ftype === 'text' ? (
                    <textarea
                      rows="3"
                      value={formValues[col] ?? ''}
                      onChange={(e) => updateFormField(col, e.target.value)}
                      placeholder={`Enter ${col}...`}
                      className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs"
                    />
                  ) : (
                    <input
                      type="number"
                      step="any"
                      value={formValues[col] ?? ''}
                      onChange={(e) => updateFormField(col, e.target.value)}
                      className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-xs font-mono"
                    />
                  )}
                </div>
              );
            })}
          </div>
        ) : (
          <textarea
            rows="10"
            value={rawJson}
            onChange={(e) => setRawJson(e.target.value)}
            className="w-full p-3 bg-slate-950 border border-slate-700 rounded-lg font-mono text-xs text-emerald-300"
          />
        )}

        <button
          type="submit"
          disabled={predicting}
          className="w-full py-2.5 bg-indigo-600 hover:bg-indigo-500 disabled:opacity-60 rounded-lg text-xs font-semibold flex items-center justify-center gap-2"
        >
          <Play className="w-3.5 h-3.5" /> {predicting ? 'Running Inference...' : 'Run Prediction'}
        </button>
      </form>

      {/* Right: Output, Explainability Chart, Drift Warnings & Human Override */}
      <div className="bg-slate-900 border border-slate-800 rounded-xl p-5 space-y-4">
        <h2 className="text-sm font-semibold text-white">Prediction, Explainability & Drift Monitor</h2>

        {!result ? (
          <p className="text-xs text-slate-500 py-8 text-center">
            Submit dynamic feature inputs to inspect predictions, top contributing features, and distribution drift warnings.
          </p>
        ) : (
          <div className="space-y-4">
            {/* Drift Warning Banner */}
            {result.hasDrift && result.driftWarnings?.length > 0 && (
              <div className="p-3 rounded-lg bg-amber-950/70 border border-amber-700 text-xs text-amber-200 space-y-1">
                <div className="font-semibold flex items-center gap-1.5">
                  <AlertTriangle className="w-4 h-4 text-amber-400" /> Data Drift Detected ({result.driftWarnings.length})
                </div>
                {result.driftWarnings.map((w, idx) => (
                  <div key={idx} className="text-[11px]">• [{w.severity}] {w.message}</div>
                ))}
              </div>
            )}

            {/* Prediction Summary */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
              <div className="col-span-2 p-3.5 bg-slate-950 rounded-lg border border-slate-800">
                <div className="text-[10px] text-slate-400 uppercase">Predicted Output</div>
                <div className="text-2xl font-bold text-indigo-400 mt-0.5 break-all">{String(result.prediction)}</div>
              </div>
              <div className="p-3.5 bg-slate-950 rounded-lg border border-slate-800">
                <div className="text-[10px] text-slate-400 uppercase">Confidence</div>
                <div className="text-lg font-bold text-emerald-400">
                  {result.confidence != null ? `${(result.confidence * 100).toFixed(1)}%` : 'N/A'}
                </div>
                {result.uncertainty != null && (
                  <div className="text-[10px] text-slate-500">Uncert: {(result.uncertainty * 100).toFixed(1)}%</div>
                )}
              </div>
              <div className="p-3.5 bg-slate-950 rounded-lg border border-slate-800">
                <div className="text-[10px] text-slate-400 uppercase">Latency / Ver</div>
                <div className="text-lg font-bold text-white">{result.latencyMs} ms</div>
                <div className="text-[10px] font-mono text-slate-400">{result.modelVersion}</div>
              </div>
            </div>

            {/* Explainability Horizontal Bar Chart */}
            <div className="p-4 bg-slate-950 rounded-lg border border-slate-800 space-y-2.5">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-semibold text-white flex items-center gap-1.5">
                  <BarChart3 className="w-3.5 h-3.5 text-indigo-400" /> Why did the model predict this?
                </h3>
                <span className="text-[10px] font-mono text-slate-500">{result.explanations?.method}</span>
              </div>
              {contributions.length === 0 ? (
                <p className="text-[11px] text-slate-500">Feature contribution data not available for this artifact.</p>
              ) : (
                <div className="space-y-2">
                  {contributions.map((c, idx) => {
                    const widthPct = Math.max(4, Math.min(100, (Math.abs(c.contribution) / maxAbs) * 100));
                    const positive = c.contribution >= 0;
                    return (
                      <div key={idx} className="space-y-0.5">
                        <div className="flex justify-between text-[11px] font-mono">
                          <span className="text-slate-300 truncate max-w-[65%]">{c.feature} <span className="text-slate-500">= {String(c.value)}</span></span>
                          <span className={positive ? 'text-emerald-400' : 'text-rose-400'}>
                            {positive ? '+' : ''}{Number(c.contribution).toFixed(4)}
                          </span>
                        </div>
                        <div className="w-full h-2 bg-slate-900 rounded-full overflow-hidden">
                          <div
                            className={`h-full rounded-full ${positive ? 'bg-emerald-500' : 'bg-rose-500'}`}
                            style={{ width: `${widthPct}%` }}
                          />
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>

            {/* Human Override / Feedback Button */}
            {!showFeedback ? (
              <button
                type="button"
                onClick={() => setShowFeedback(true)}
                className="w-full py-2 rounded-lg bg-slate-800 hover:bg-slate-700 text-xs font-medium text-amber-300 flex items-center justify-center gap-1.5"
              >
                <MessageSquarePlus className="w-3.5 h-3.5" /> Flag Incorrect Prediction / Submit Override
              </button>
            ) : (
              <form onSubmit={handleSubmitFeedback} className="p-3.5 bg-slate-950 border border-amber-800/70 rounded-lg space-y-2.5">
                <div className="text-xs font-semibold text-amber-300">Log Human Override / Feedback</div>
                <input
                  value={correctedLabel}
                  onChange={(e) => setCorrectedLabel(e.target.value)}
                  placeholder="Correct label / target value"
                  required
                  className="w-full px-3 py-1.5 bg-slate-900 border border-slate-700 rounded text-xs"
                />
                <input
                  value={feedbackNotes}
                  onChange={(e) => setFeedbackNotes(e.target.value)}
                  placeholder="Optional reason/notes"
                  className="w-full px-3 py-1.5 bg-slate-900 border border-slate-700 rounded text-xs"
                />
                <label className="flex items-center gap-2 text-[11px] text-slate-400 cursor-pointer">
                  <input type="checkbox" checked={verifyImmediately} onChange={(e) => setVerifyImmediately(e.target.checked)} className="accent-emerald-500" />
                  Mark verified immediately (ready for one-click Retrain)
                </label>
                <div className="flex justify-end gap-2">
                  <button type="button" onClick={() => setShowFeedback(false)} className="px-3 py-1 text-xs rounded bg-slate-800 text-slate-300">Cancel</button>
                  <button type="submit" className="px-3 py-1 text-xs rounded bg-amber-600 hover:bg-amber-500 text-white font-semibold">Submit Override</button>
                </div>
              </form>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
