import io
import json
import os
import sys

import joblib
import pandas as pd
import pytest
from fastapi.testclient import TestClient
from sklearn.ensemble import RandomForestClassifier

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

import app as ml_app  # noqa: E402
from byom_validator import validate_byom_isolated  # noqa: E402
from dataset_utils import validate_dataset_filename_and_bytes  # noqa: E402
from inference_utils import compute_drift_warnings  # noqa: E402
from train import train_model_artifact  # noqa: E402

client = TestClient(ml_app.app)


def test_health_endpoint():
    resp = client.get("/health")
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "UP"


@pytest.mark.parametrize("bad_name", ["photo.png", "scan.jpg", "clip.mp4", "movie.mov", "anim.gif", "virus.exe"])
def test_reject_media_and_executable_uploads(bad_name):
    resp = client.post(
        "/inspect",
        files={"file": (bad_name, b"not-real-csv-data", "application/octet-stream")},
    )
    assert resp.status_code == 400
    assert "blocked" in resp.json()["detail"].lower() or "unsupported" in resp.json()["detail"].lower()


def test_reject_png_magic_bytes_disguised_as_csv():
    png_bytes = b"\x89PNG\r\n\x1a\n" + b"\x00" * 32
    with pytest.raises(ValueError, match="signature"):
        validate_dataset_filename_and_bytes("fake.csv", png_bytes)


def test_inspect_safe_ipynb_without_executing():
    nb = {
        "cells": [
            {"cell_type": "markdown", "source": ["# Sample Notebook\n", "Notes about churn"]},
            {"cell_type": "code", "source": ["raise RuntimeError('MUST NEVER EXECUTE')"]},
        ],
        "metadata": {},
        "nbformat": 4,
        "nbformat_minor": 5,
    }
    raw = json.dumps(nb).encode("utf-8")
    resp = client.post(
        "/inspect",
        files={"file": ("analysis.ipynb", raw, "application/json")},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["dataset_format"] == "ipynb"
    assert body["row_count"] == 2


def test_missing_dataset_fails_explicitly_without_iris_fallback(tmp_path):
    with pytest.raises(FileNotFoundError, match="Silent fallback"):
        train_model_artifact(
            dataset_path=str(tmp_path / "does_not_exist.csv"),
            output_dir=str(tmp_path / "out"),
        )


def test_train_predict_explain_and_drift_flow(tmp_path):
    csv_path = tmp_path / "sample.csv"
    df = pd.DataFrame({
        "income": [30, 32, 35, 38, 40, 42, 80, 82, 85, 88, 90, 92, 31, 36, 84, 91],
        "tier": ["low"] * 6 + ["high"] * 6 + ["low", "low", "high", "high"],
        "label": ["no"] * 6 + ["yes"] * 6 + ["no", "no", "yes", "yes"],
    })
    df.to_csv(csv_path, index=False)

    out_dir = tmp_path / "artifacts"
    metadata, passed = train_model_artifact(
        dataset_path=str(csv_path),
        output_dir=str(out_dir),
        target_column="label",
        feature_columns=["income", "tier"],
        algorithm="RandomForestClassifier",
        min_accuracy=0.5,
        baseline_accuracy=0.0,
    )
    assert passed is True
    assert os.path.exists(out_dir / "model.joblib")
    assert os.path.exists(out_dir / "metadata.json")
    assert "income" in metadata["training_stats"]

    # Normal prediction with explainability
    pred_resp = client.post(
        "/predict",
        json={
            "artifact_path": str(out_dir / "model.joblib"),
            "metadata_path": str(out_dir / "metadata.json"),
            "features": {"income": 88, "tier": "high"},
            "model_version": "v1",
        },
    )
    assert pred_resp.status_code == 200
    body = pred_resp.json()
    assert "prediction" in body
    assert "explanations" in body
    assert len(body["explanations"]["contributions"]) > 0
    assert body["has_drift"] is False

    # Out-of-range + unseen category triggers drift warnings
    drift_resp = client.post(
        "/predict",
        json={
            "artifact_path": str(out_dir / "model.joblib"),
            "metadata_path": str(out_dir / "metadata.json"),
            "features": {"income": 5000, "tier": "ultra_vip"},
            "model_version": "v1",
        },
    )
    assert drift_resp.status_code == 200
    dbody = drift_resp.json()
    assert dbody["has_drift"] is True
    drift_types = {w["drift_type"] for w in dbody["drift_warnings"]}
    assert "OUT_OF_RANGE" in drift_types
    assert "UNSEEN_CATEGORY" in drift_types


def test_byom_isolated_validation_joblib(tmp_path):
    X = pd.DataFrame({"f1": [1, 2, 3, 4], "f2": [5, 6, 7, 8]})
    y = [0, 0, 1, 1]
    clf = RandomForestClassifier(n_estimators=10, random_state=42).fit(X, y)
    art_path = tmp_path / "custom.joblib"
    meta_path = tmp_path / "metadata.json"
    joblib.dump(clf, art_path)
    meta_path.write_text(json.dumps({
        "task_type": "CLASSIFICATION",
        "feature_names": ["f1", "f2"],
        "feature_types": {"f1": "numeric", "f2": "numeric"},
        "target_classes": ["0", "1"],
    }))
    report = validate_byom_isolated(str(art_path), str(meta_path))
    assert report["valid"] is True
    assert report["artifact_format"] == "joblib"
    assert len(report["warnings"]) >= 1
    assert len(report["artifact_sha256"]) == 64


def test_drift_helper_zscore():
    stats = {
        "age": {"type": "numeric", "min": 18, "max": 100, "mean": 40, "std": 5, "q1": 36, "q3": 44, "iqr": 8}
    }
    warnings = compute_drift_warnings({"age": 70}, stats, zscore_threshold=3.0)
    assert len(warnings) == 1
    assert warnings[0]["drift_type"] == "Z_SCORE"
