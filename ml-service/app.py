import json
import os
import tempfile
import threading
import time
from typing import Any

import joblib
import numpy as np
import pandas as pd
from fastapi import Body, FastAPI, File, Form, HTTPException, UploadFile
from pydantic import BaseModel

from byom_validator import validate_byom_isolated
from dataset_utils import (
    RECOMMENDED_MODELS,
    build_schema_report,
    infer_task_type,
    load_dataframe,
    validate_dataset_filename_and_bytes,
)
from inference_utils import compute_drift_warnings, compute_explanations
from train import train_model_artifact

app = FastAPI(title="Project 066 — ML Service (Multi-Model Inference & Training)", version="2.0.0")

ARTIFACTS_DIR = os.getenv("ARTIFACTS_DIR", "artifacts")
DEFAULT_MODEL_PATH = os.getenv("MODEL_PATH", "artifacts/model.joblib")
INTERNAL_TOKEN = os.getenv("ML_SERVICE_INTERNAL_TOKEN", "")

_cache_lock = threading.Lock()
_model_cache: dict[str, dict[str, Any]] = {}


def _load_model_entry(artifact_path: str, metadata_path: str | None = None, artifact_format: str | None = None) -> dict[str, Any]:
    if not artifact_path or not os.path.exists(artifact_path):
        raise HTTPException(status_code=404, detail=f"Model artifact not found at '{artifact_path}'")

    mtime = os.path.getmtime(artifact_path)
    cache_key = f"{os.path.abspath(artifact_path)}::{mtime}"
    with _cache_lock:
        if cache_key in _model_cache:
            return _model_cache[cache_key]

    ext = (artifact_format or os.path.splitext(artifact_path)[1].lstrip(".")).lower()
    metadata: dict[str, Any] = {}
    if metadata_path and os.path.exists(metadata_path):
        with open(metadata_path, "r", encoding="utf-8") as f:
            metadata = json.load(f)
    else:
        sibling = os.path.join(os.path.dirname(artifact_path), "metadata.json")
        if os.path.exists(sibling):
            with open(sibling, "r", encoding="utf-8") as f:
                metadata = json.load(f)

    if ext == "onnx":
        import onnxruntime as ort

        model_obj = ort.InferenceSession(artifact_path, providers=["CPUExecutionProvider"])
        entry = {
            "model": model_obj,
            "artifact_format": "onnx",
            "metadata": metadata,
            "feature_names": metadata.get("feature_names", []),
            "feature_types": metadata.get("feature_types", {}),
            "task_type": str(metadata.get("task_type", "CLASSIFICATION")).upper(),
            "target_classes": metadata.get("target_classes", []),
            "training_stats": metadata.get("training_stats", {}),
        }
    elif ext in ("joblib", "pkl"):
        loaded = joblib.load(artifact_path)
        if isinstance(loaded, dict):
            model_obj = loaded.get("pipeline") or loaded.get("model")
            feature_names = metadata.get("feature_names") or loaded.get("feature_names", [])
            feature_types = metadata.get("feature_types") or loaded.get("feature_types", {c: "numeric" for c in feature_names})
            task_type = str(metadata.get("task_type") or loaded.get("task_type") or "CLASSIFICATION").upper()
            target_classes = metadata.get("target_classes") or loaded.get("target_classes", [])
        else:
            model_obj = loaded
            feature_names = metadata.get("feature_names", [])
            feature_types = metadata.get("feature_types", {c: "numeric" for c in feature_names})
            task_type = str(metadata.get("task_type", "CLASSIFICATION")).upper()
            target_classes = metadata.get("target_classes", [])

        entry = {
            "model": model_obj,
            "artifact_format": ext,
            "metadata": metadata,
            "feature_names": feature_names,
            "feature_types": feature_types,
            "task_type": task_type,
            "target_classes": target_classes,
            "training_stats": metadata.get("training_stats", {}),
        }
    else:
        raise HTTPException(status_code=400, detail=f"Unsupported model artifact format '{ext}'")

    with _cache_lock:
        if len(_model_cache) >= 24:
            _model_cache.pop(next(iter(_model_cache)))
        _model_cache[cache_key] = entry
    return entry


@app.get("/health")
def health():
    return {
        "status": "UP",
        "service": "mlops-ml-service",
        "version": "2.0.0",
        "models_cached": len(_model_cache),
        "default_model_available": os.path.exists(DEFAULT_MODEL_PATH),
    }


@app.get("/algorithms")
def get_algorithms(task_type: str | None = None):
    if task_type:
        key = task_type.upper()
        if key not in RECOMMENDED_MODELS:
            raise HTTPException(status_code=400, detail=f"Unknown task_type '{task_type}'")
        return {"task_type": key, "models": RECOMMENDED_MODELS[key]}
    return {"recommended_models": RECOMMENDED_MODELS}


@app.post("/inspect")
async def inspect_dataset(
    file: UploadFile = File(...),
    target_column: str | None = Form(default=None),
):
    content = await file.read()
    try:
        ext = validate_dataset_filename_and_bytes(file.filename or "", content)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))

    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(delete=False, suffix=ext) as tmp:
            tmp.write(content)
            tmp_path = tmp.name
        df, fmt = load_dataframe(tmp_path, ext.lstrip("."))
        return build_schema_report(df, fmt, target_column)
    except (ValueError, FileNotFoundError) as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    finally:
        if tmp_path and os.path.exists(tmp_path):
            os.remove(tmp_path)


class InspectPathRequest(BaseModel):
    dataset_path: str
    dataset_format: str | None = None
    target_column: str | None = None


@app.post("/inspect-path")
def inspect_dataset_path(req: InspectPathRequest):
    try:
        df, fmt = load_dataframe(req.dataset_path, req.dataset_format)
        return build_schema_report(df, fmt, req.target_column)
    except FileNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc))
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))


class TrainRequest(BaseModel):
    dataset_path: str
    output_dir: str
    dataset_format: str | None = None
    target_column: str | None = None
    feature_columns: list[str] | None = None
    dropped_columns: list[str] | None = None
    task_type: str | None = None
    algorithm: str | None = None
    missing_value_rule: str = "drop"
    remove_duplicates: bool = True
    min_accuracy: float = 0.0
    baseline_accuracy: float = 0.0
    model_version: str = "v1"


@app.post("/train")
def train_endpoint(req: TrainRequest):
    try:
        metadata, passed = train_model_artifact(
            dataset_path=req.dataset_path,
            output_dir=req.output_dir,
            target_column=req.target_column,
            feature_columns=req.feature_columns,
            dropped_columns=req.dropped_columns,
            task_type=req.task_type,
            algorithm=req.algorithm,
            missing_value_rule=req.missing_value_rule,
            remove_duplicates=req.remove_duplicates,
            min_accuracy=req.min_accuracy,
            baseline_accuracy=req.baseline_accuracy,
            dataset_format=req.dataset_format,
            model_version=req.model_version,
        )
        return {
            "passed": passed,
            "metadata": metadata,
            "artifact_path": os.path.join(req.output_dir, "model.joblib") if passed else None,
            "metadata_path": os.path.join(req.output_dir, "metadata.json"),
        }
    except FileNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc))
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))


class ValidateByomRequest(BaseModel):
    artifact_path: str
    metadata_path: str


@app.post("/validate-byom")
def validate_byom(req: ValidateByomRequest):
    try:
        report = validate_byom_isolated(req.artifact_path, req.metadata_path)
        return report
    except FileNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc))
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))


@app.post("/predict")
def predict(payload: dict[str, Any] = Body(...)):
    t0 = time.perf_counter()
    artifact_path = payload.get("artifact_path") or DEFAULT_MODEL_PATH
    metadata_path = payload.get("metadata_path")
    artifact_format = payload.get("artifact_format")
    model_version = payload.get("model_version", "v1")
    zscore_threshold = float(payload.get("drift_zscore_threshold", 3.0))

    features = payload.get("features") if isinstance(payload.get("features"), dict) else payload
    entry = _load_model_entry(artifact_path, metadata_path, artifact_format)

    model = entry["model"]
    feature_names = entry["feature_names"]
    feature_types = entry["feature_types"]
    task_type = entry["task_type"]
    target_classes = entry["target_classes"]
    training_stats = entry["training_stats"]
    fmt = entry["artifact_format"]

    if not feature_names:
        raise HTTPException(status_code=400, detail="Model schema has no feature_names defined.")

    missing = [col for col in feature_names if col not in features]
    if missing:
        raise HTTPException(status_code=400, detail=f"Missing required feature(s): {missing}")

    sanitized_row: dict[str, Any] = {}
    for col in feature_names:
        ftype = feature_types.get(col, "numeric")
        val = features[col]
        if ftype == "numeric":
            try:
                sanitized_row[col] = float(val)
            except (TypeError, ValueError):
                raise HTTPException(status_code=400, detail=f"Feature '{col}' must be numeric; got '{val}'.")
        else:
            sanitized_row[col] = str(val)

    confidence: float | None = None
    uncertainty: float | None = None
    pred_value: Any

    try:
        if fmt == "onnx":
            input_name = model.get_inputs()[0].name
            arr = np.array([[float(sanitized_row[c]) if feature_types.get(c, "numeric") == "numeric" else 0.0 for c in feature_names]], dtype=np.float32)
            outputs = model.run(None, {input_name: arr})
            raw_pred = outputs[0][0]
            pred_value = raw_pred.item() if hasattr(raw_pred, "item") else raw_pred
            if len(outputs) > 1 and outputs[1] is not None:
                try:
                    probs = outputs[1][0]
                    if isinstance(probs, dict):
                        confidence = round(float(max(probs.values())), 4)
                    elif hasattr(probs, "__len__"):
                        confidence = round(float(np.max(probs)), 4)
                    uncertainty = round(max(0.0, 1.0 - confidence), 4) if confidence is not None else None
                except Exception:
                    confidence = None
        elif task_type == "TEXT_CLASSIFICATION":
            text_val = str(sanitized_row[feature_names[0]])
            raw_pred = model.predict([text_val])[0]
            pred_value = raw_pred.item() if hasattr(raw_pred, "item") else raw_pred
            if hasattr(model, "predict_proba"):
                confidence = round(float(np.max(model.predict_proba([text_val])[0])), 4)
                uncertainty = round(max(0.0, 1.0 - confidence), 4)
        else:
            df = pd.DataFrame([sanitized_row], columns=feature_names)
            try:
                raw_pred = model.predict(df)[0]
                proba_source = df
            except Exception:
                raw_pred = model.predict(df.values)[0]
                proba_source = df.values
            pred_value = raw_pred.item() if hasattr(raw_pred, "item") else raw_pred
            if hasattr(model, "predict_proba") and task_type != "REGRESSION":
                confidence = round(float(np.max(model.predict_proba(proba_source)[0])), 4)
                uncertainty = round(max(0.0, 1.0 - confidence), 4)
            elif task_type == "REGRESSION":
                confidence = None
                uncertainty = None
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(status_code=400, detail=f"Inference failed: {exc}")

    explanations = compute_explanations(model, fmt, sanitized_row, feature_names, feature_types, training_stats, task_type)
    drift_warnings = compute_drift_warnings(sanitized_row, training_stats, zscore_threshold=zscore_threshold)
    latency_ms = round((time.perf_counter() - t0) * 1000.0, 2)

    return {
        "prediction": pred_value,
        "confidence": confidence,
        "uncertainty": uncertainty,
        "model_version": model_version,
        "task_type": task_type,
        "target_classes": target_classes,
        "latency_ms": latency_ms,
        "explanations": explanations,
        "drift_warnings": drift_warnings,
        "has_drift": len(drift_warnings) > 0,
    }
