import argparse
import hashlib
import json
import os
import subprocess
import sys
import time
from typing import Any

import numpy as np
import pandas as pd


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _build_smoke_row(metadata: dict[str, Any]) -> dict[str, Any]:
    feature_names = metadata.get("feature_names") or []
    feature_types = metadata.get("feature_types") or {}
    cat_opts = metadata.get("categorical_options") or {}
    row: dict[str, Any] = {}
    for col in feature_names:
        ftype = feature_types.get(col, "numeric")
        if ftype == "categorical":
            opts = cat_opts.get(col) or ["sample"]
            row[col] = str(opts[0])
        elif ftype == "text":
            row[col] = "sample validation text input"
        else:
            row[col] = 0.0
    return row


def _worker_validate(artifact_path: str, metadata_path: str) -> dict[str, Any]:
    """Runs inside an isolated subprocess with stripped environment and timeout."""
    try:
        import resource  # POSIX only

        resource.setrlimit(resource.RLIMIT_AS, (1024 * 1024 * 1024, 1024 * 1024 * 1024))
    except Exception:
        pass

    with open(metadata_path, "r", encoding="utf-8") as f:
        metadata = json.load(f)

    ext = os.path.splitext(artifact_path)[1].lower().lstrip(".")
    feature_names = metadata.get("feature_names")
    if not isinstance(feature_names, list) or len(feature_names) == 0:
        raise ValueError("metadata.json must include a non-empty 'feature_names' array.")
    task_type = str(metadata.get("task_type", "")).upper()
    if task_type not in ("CLASSIFICATION", "REGRESSION", "TEXT_CLASSIFICATION"):
        raise ValueError("metadata.json must specify task_type: CLASSIFICATION, REGRESSION, or TEXT_CLASSIFICATION.")

    warnings: list[str] = []
    smoke_row = _build_smoke_row(metadata)
    t0 = time.perf_counter()

    if ext == "onnx":
        import onnxruntime as ort

        sess = ort.InferenceSession(artifact_path, providers=["CPUExecutionProvider"])
        input_info = sess.get_inputs()[0]
        arr = np.array([[float(smoke_row[c]) if metadata.get("feature_types", {}).get(c, "numeric") == "numeric" else 0.0 for c in feature_names]], dtype=np.float32)
        outputs = sess.run(None, {input_info.name: arr})
        pred = outputs[0][0].item() if hasattr(outputs[0][0], "item") else str(outputs[0][0])
        latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)
        return {
            "valid": True,
            "artifact_format": "onnx",
            "onnx_input_name": input_info.name,
            "onnx_input_shape": [str(s) for s in input_info.shape],
            "smoke_test_prediction": pred,
            "avg_latency_ms": latency_ms,
            "warnings": warnings,
        }
    elif ext in ("joblib", "pkl"):
        import joblib

        warnings.append(
            "Pickle/joblib artifacts can execute arbitrary code if tampered with. Keep source trusted and prefer ONNX for portable production models."
        )
        loaded = joblib.load(artifact_path)
        model = loaded.get("pipeline") or loaded.get("model") if isinstance(loaded, dict) else loaded
        if not hasattr(model, "predict"):
            raise ValueError("Uploaded artifact does not expose a .predict() method.")
        if task_type == "TEXT_CLASSIFICATION":
            pred_raw = model.predict([str(smoke_row[feature_names[0]])])[0]
        else:
            df = pd.DataFrame([smoke_row], columns=feature_names)
            try:
                pred_raw = model.predict(df)[0]
            except Exception:
                pred_raw = model.predict(df.values)[0]
        pred = pred_raw.item() if hasattr(pred_raw, "item") else pred_raw
        latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)
        return {
            "valid": True,
            "artifact_format": ext,
            "smoke_test_prediction": pred,
            "avg_latency_ms": latency_ms,
            "warnings": warnings,
        }
    else:
        raise ValueError(f"Unsupported model artifact format '.{ext}'. Allowed: .onnx, .joblib, .pkl")


def validate_byom_isolated(artifact_path: str, metadata_path: str, timeout_sec: int = 15) -> dict[str, Any]:
    if not os.path.exists(artifact_path):
        raise FileNotFoundError(f"Model artifact not found: {artifact_path}")
    if not os.path.exists(metadata_path):
        raise FileNotFoundError(f"Metadata schema file not found: {metadata_path}")

    artifact_size = os.path.getsize(artifact_path)
    artifact_hash = sha256_file(artifact_path)

    # Minimal clean environment so no backend secrets/tokens are exposed to the validation worker
    safe_env = {
        "PATH": os.environ.get("PATH", ""),
        "SYSTEMROOT": os.environ.get("SYSTEMROOT", ""),
        "PYTHONNOUSERSITE": "1",
    }

    proc = subprocess.run(
        [sys.executable, os.path.abspath(__file__), "--worker", "--artifact", artifact_path, "--metadata", metadata_path],
        capture_output=True,
        text=True,
        timeout=timeout_sec,
        env=safe_env,
    )
    if proc.returncode != 0:
        err = (proc.stderr or proc.stdout or "Validation subprocess failed").strip()
        raise ValueError(f"Isolated BYOM validation failed: {err}")

    report = json.loads(proc.stdout.strip().splitlines()[-1])
    report["artifact_sha256"] = artifact_hash
    report["artifact_size_bytes"] = artifact_size
    return report


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--worker", action="store_true")
    parser.add_argument("--artifact", required=True)
    parser.add_argument("--metadata", required=True)
    args = parser.parse_args()

    if args.worker:
        try:
            res = _worker_validate(args.artifact, args.metadata)
            print(json.dumps(res))
        except Exception as exc:
            print(str(exc), file=sys.stderr)
            sys.exit(1)
    else:
        print(json.dumps(validate_byom_isolated(args.artifact, args.metadata), indent=2))


if __name__ == "__main__":
    main()
