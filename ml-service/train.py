import argparse
import json
import os
import sys
import time
from typing import Any

import joblib
import numpy as np
import pandas as pd
from sklearn.compose import ColumnTransformer
from sklearn.ensemble import (
    GradientBoostingClassifier,
    GradientBoostingRegressor,
    RandomForestClassifier,
    RandomForestRegressor,
)
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.impute import SimpleImputer
from sklearn.linear_model import LinearRegression, LogisticRegression
from sklearn.metrics import (
    accuracy_score,
    confusion_matrix,
    f1_score,
    mean_absolute_error,
    mean_squared_error,
    precision_score,
    r2_score,
    recall_score,
)
from sklearn.model_selection import train_test_split
from sklearn.naive_bayes import MultinomialNB
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import OneHotEncoder, StandardScaler

from dataset_utils import RECOMMENDED_MODELS, infer_task_type, load_dataframe

CLASSIFIERS = {
    "RandomForestClassifier": lambda: RandomForestClassifier(n_estimators=100, random_state=42),
    "LogisticRegression": lambda: LogisticRegression(max_iter=1000, random_state=42),
    "GradientBoostingClassifier": lambda: GradientBoostingClassifier(random_state=42),
}

REGRESSORS = {
    "RandomForestRegressor": lambda: RandomForestRegressor(n_estimators=100, random_state=42),
    "LinearRegression": lambda: LinearRegression(),
    "GradientBoostingRegressor": lambda: GradientBoostingRegressor(random_state=42),
}

TEXT_CLASSIFIERS = {
    "TfidfLogisticRegression": lambda: LogisticRegression(max_iter=1000, random_state=42),
    "TfidfMultinomialNB": lambda: MultinomialNB(),
}


def compute_training_stats(X: pd.DataFrame, feature_types: dict[str, str]) -> dict[str, Any]:
    stats: dict[str, Any] = {}
    for col in X.columns:
        ftype = feature_types[col]
        if ftype == "numeric":
            s = pd.to_numeric(X[col], errors="coerce").dropna()
            if s.empty:
                stats[col] = {"type": "numeric", "min": 0.0, "max": 0.0, "mean": 0.0, "std": 0.0, "q1": 0.0, "q3": 0.0, "iqr": 0.0}
                continue
            q1 = float(s.quantile(0.25))
            q3 = float(s.quantile(0.75))
            stats[col] = {
                "type": "numeric",
                "min": round(float(s.min()), 6),
                "max": round(float(s.max()), 6),
                "mean": round(float(s.mean()), 6),
                "std": round(float(s.std(ddof=0)), 6),
                "q1": round(q1, 6),
                "q3": round(q3, 6),
                "iqr": round(q3 - q1, 6),
            }
        elif ftype == "categorical":
            vc = X[col].dropna().astype(str).value_counts(normalize=True).head(50)
            stats[col] = {
                "type": "categorical",
                "categories": [str(k) for k in vc.index.tolist()],
                "frequencies": {str(k): round(float(v), 4) for k, v in vc.items()},
            }
        else:
            lens = X[col].dropna().astype(str).str.len()
            stats[col] = {
                "type": "text",
                "min_length": int(lens.min()) if not lens.empty else 0,
                "max_length": int(lens.max()) if not lens.empty else 0,
                "mean_length": round(float(lens.mean()), 2) if not lens.empty else 0.0,
            }
    return stats


def _numeric_imputer_strategy(missing_rule: str) -> str:
    if missing_rule == "mean":
        return "mean"
    if missing_rule == "mode":
        return "most_frequent"
    return "median"


def _detect_feature_types(X: pd.DataFrame, task_type: str) -> dict[str, str]:
    ftypes: dict[str, str] = {}
    for col in X.columns:
        if task_type == "TEXT_CLASSIFICATION" and X[col].dtype == object:
            ftypes[col] = "text"
        elif pd.api.types.is_numeric_dtype(X[col]):
            ftypes[col] = "numeric"
        elif X[col].dtype == object and (X[col].dropna().astype(str).str.len().mean() or 0) >= 60:
            ftypes[col] = "text"
        else:
            ftypes[col] = "categorical"
    return ftypes


def build_pipeline(
    X: pd.DataFrame,
    task_type: str,
    algorithm: str,
    missing_value_rule: str,
    feature_types: dict[str, str],
) -> tuple[Pipeline, str]:
    if task_type == "TEXT_CLASSIFICATION":
        selected_algo = algorithm if algorithm in TEXT_CLASSIFIERS else "TfidfLogisticRegression"
        estimator = TEXT_CLASSIFIERS[selected_algo]()
        text_col = next((c for c, t in feature_types.items() if t == "text"), X.columns[0])
        pipe = Pipeline([
            ("tfidf", TfidfVectorizer(max_features=5000, stop_words="english")),
            ("model", estimator),
        ])
        return pipe, selected_algo

    numeric_cols = [c for c, t in feature_types.items() if t == "numeric"]
    categorical_cols = [c for c, t in feature_types.items() if t == "categorical"]
    text_cols = [c for c, t in feature_types.items() if t == "text"]

    transformers = []
    if numeric_cols:
        transformers.append((
            "num",
            Pipeline([
                ("imputer", SimpleImputer(strategy=_numeric_imputer_strategy(missing_value_rule))),
                ("scaler", StandardScaler()),
            ]),
            numeric_cols,
        ))
    if categorical_cols:
        transformers.append((
            "cat",
            Pipeline([
                ("imputer", SimpleImputer(strategy="most_frequent")),
                ("onehot", OneHotEncoder(handle_unknown="ignore", sparse_output=False)),
            ]),
            categorical_cols,
        ))
    for i, tc in enumerate(text_cols):
        transformers.append((
            f"txt_{i}",
            TfidfVectorizer(max_features=1000, stop_words="english"),
            tc,
        ))

    if not transformers:
        raise ValueError("No valid feature columns available for training.")

    preprocessor = ColumnTransformer(transformers=transformers, remainder="drop")

    if task_type == "REGRESSION":
        selected_algo = algorithm if algorithm in REGRESSORS else "RandomForestRegressor"
        estimator = REGRESSORS[selected_algo]()
    else:
        selected_algo = algorithm if algorithm in CLASSIFIERS else "RandomForestClassifier"
        estimator = CLASSIFIERS[selected_algo]()

    pipe = Pipeline([
        ("preprocessor", preprocessor),
        ("model", estimator),
    ])
    return pipe, selected_algo


def train_model_artifact(
    dataset_path: str,
    output_dir: str,
    target_column: str | None = None,
    feature_columns: list[str] | None = None,
    dropped_columns: list[str] | None = None,
    task_type: str | None = None,
    algorithm: str | None = None,
    missing_value_rule: str = "drop",
    remove_duplicates: bool = True,
    min_accuracy: float = 0.0,
    baseline_accuracy: float = 0.0,
    dataset_format: str | None = None,
    model_version: str = "v1",
) -> tuple[dict[str, Any], bool]:
    # Explicitly fail if dataset_path is missing or invalid (NO load_iris fallback!)
    if not dataset_path or not os.path.exists(dataset_path):
        raise FileNotFoundError(
            f"Dataset path is missing or does not exist: '{dataset_path}'. "
            "Silent fallback to Iris has been disabled. Provide a valid dataset file."
        )

    df, detected_fmt = load_dataframe(dataset_path, dataset_format)

    if remove_duplicates:
        df = df.drop_duplicates().reset_index(drop=True)

    target_col = target_column if target_column else df.columns[-1]
    if target_col not in df.columns:
        raise ValueError(f"Selected target column '{target_col}' not found in dataset columns: {list(df.columns)}")

    drop_set = set(dropped_columns or [])
    drop_set.discard(target_col)

    if feature_columns:
        missing_feats = [c for c in feature_columns if c not in df.columns]
        if missing_feats:
            raise ValueError(f"Requested feature columns not found: {missing_feats}")
        feat_cols = [c for c in feature_columns if c != target_col and c not in drop_set]
    else:
        feat_cols = [c for c in df.columns if c != target_col and c not in drop_set]

    if not feat_cols:
        raise ValueError("At least one feature column must be selected after dropping ID/target columns.")

    # Drop rows with missing target always
    df = df.dropna(subset=[target_col]).copy()
    if missing_value_rule == "drop":
        df = df.dropna(subset=feat_cols).copy()

    if len(df) < 10:
        raise ValueError(f"Insufficient usable rows ({len(df)}) after missing-value handling. Minimum is 10 rows.")

    resolved_task = (task_type or infer_task_type(df[[*feat_cols, target_col]], target_col, detected_fmt)).upper()
    if resolved_task not in RECOMMENDED_MODELS:
        raise ValueError(f"Unsupported task type '{resolved_task}'.")

    X = df[feat_cols].copy()
    y = df[target_col].copy()

    if resolved_task == "REGRESSION":
        y = pd.to_numeric(y, errors="coerce")
        valid_mask = y.notna()
        X = X.loc[valid_mask]
        y = y.loc[valid_mask]
        if len(y) < 10:
            raise ValueError("Insufficient numeric target rows for regression after coercion.")
    else:
        y = y.astype(str)

    feature_types = _detect_feature_types(X, resolved_task)
    # If text classification, keep primary text feature string series for TfidfVectorizer
    if resolved_task == "TEXT_CLASSIFICATION":
        primary_text_col = next((c for c, t in feature_types.items() if t == "text"), feat_cols[0])
        feat_cols = [primary_text_col]
        X = X[[primary_text_col]].copy()
        X[primary_text_col] = X[primary_text_col].fillna("").astype(str)
        feature_types = {primary_text_col: "text"}

    stratify = None
    if resolved_task in ("CLASSIFICATION", "TEXT_CLASSIFICATION"):
        counts = y.value_counts()
        if len(counts) >= 2 and counts.min() >= 2:
            stratify = y

    X_train, X_test, y_train, y_test = train_test_split(
        X, y, test_size=0.2, random_state=42, stratify=stratify
    )

    pipe, selected_algo = build_pipeline(X_train, resolved_task, algorithm or "", missing_value_rule, feature_types)

    if resolved_task == "TEXT_CLASSIFICATION":
        text_col = feat_cols[0]
        pipe.fit(X_train[text_col].astype(str), y_train)
        preds = pipe.predict(X_test[text_col].astype(str))
        t0 = time.perf_counter()
        _ = pipe.predict(X_test[text_col].astype(str).head(min(10, len(X_test))))
        avg_latency_ms = round(((time.perf_counter() - t0) * 1000.0) / max(min(10, len(X_test)), 1), 3)
    else:
        pipe.fit(X_train, y_train)
        preds = pipe.predict(X_test)
        t0 = time.perf_counter()
        _ = pipe.predict(X_test.head(min(10, len(X_test))))
        avg_latency_ms = round(((time.perf_counter() - t0) * 1000.0) / max(min(10, len(X_test)), 1), 3)

    if resolved_task == "REGRESSION":
        mae = float(mean_absolute_error(y_test, preds))
        rmse = float(np.sqrt(mean_squared_error(y_test, preds)))
        r2 = float(r2_score(y_test, preds))
        metrics = {
            "task_type": resolved_task,
            "algorithm": selected_algo,
            "mae": round(mae, 4),
            "rmse": round(rmse, 4),
            "r2": round(r2, 4),
            "primary_metric_name": "r2",
            "primary_metric_value": round(r2, 4),
            "achieved_accuracy": round(r2, 4),  # backward-compatible alias for CI callback
            "min_accuracy": min_accuracy,
            "baseline_accuracy": baseline_accuracy,
            "avg_latency_ms": avg_latency_ms,
        }
        primary_score = r2
        target_classes = []
    else:
        acc = float(accuracy_score(y_test, preds))
        prec = float(precision_score(y_test, preds, average="weighted", zero_division=0))
        rec = float(recall_score(y_test, preds, average="weighted", zero_division=0))
        f1 = float(f1_score(y_test, preds, average="weighted", zero_division=0))
        labels = sorted(list(set(y_train.tolist()) | set(y_test.tolist())))
        cm = confusion_matrix(y_test, preds, labels=labels).tolist()
        metrics = {
            "task_type": resolved_task,
            "algorithm": selected_algo,
            "accuracy": round(acc, 4),
            "precision": round(prec, 4),
            "recall": round(rec, 4),
            "f1": round(f1, 4),
            "confusion_matrix": {"labels": labels, "matrix": cm},
            "primary_metric_name": "accuracy",
            "primary_metric_value": round(acc, 4),
            "achieved_accuracy": round(acc, 4),
            "min_accuracy": min_accuracy,
            "baseline_accuracy": baseline_accuracy,
            "avg_latency_ms": avg_latency_ms,
        }
        primary_score = acc
        target_classes = [str(c) for c in labels]

    categorical_options = {
        col: sorted(X_train[col].dropna().astype(str).unique().tolist()[:50])
        for col, t in feature_types.items()
        if t == "categorical"
    }
    training_stats = compute_training_stats(X_train, feature_types)

    os.makedirs(output_dir, exist_ok=True)
    metadata = {
        "model_version": model_version,
        "origin_type": "PLATFORM_TRAINED",
        "artifact_format": "joblib",
        "task_type": resolved_task,
        "algorithm": selected_algo,
        "dataset_format": detected_fmt,
        "target_column": target_col,
        "feature_names": feat_cols,
        "feature_types": feature_types,
        "categorical_options": categorical_options,
        "target_classes": target_classes,
        "missing_value_rule": missing_value_rule,
        "rows_used": int(len(df)),
        "train_rows": int(len(X_train)),
        "test_rows": int(len(X_test)),
        "metrics": metrics,
        "training_stats": training_stats,
    }

    with open(os.path.join(output_dir, "metrics.json"), "w", encoding="utf-8") as f:
        json.dump(metrics, f, indent=2)
    with open(os.path.join(output_dir, "metadata.json"), "w", encoding="utf-8") as f:
        json.dump(metadata, f, indent=2)

    passed = (primary_score >= min_accuracy) and (primary_score >= baseline_accuracy)
    if passed:
        artifact_path = os.path.join(output_dir, "model.joblib")
        joblib.dump(
            {
                "pipeline": pipe,
                "feature_names": feat_cols,
                "feature_types": feature_types,
                "task_type": resolved_task,
                "target_classes": target_classes,
                "algorithm": selected_algo,
            },
            artifact_path,
        )
        metadata["artifact_size_bytes"] = os.path.getsize(artifact_path)
        with open(os.path.join(output_dir, "metadata.json"), "w", encoding="utf-8") as f:
            json.dump(metadata, f, indent=2)

    return metadata, passed


def main():
    parser = argparse.ArgumentParser(description="Dynamic MLOps Pipeline Trainer")
    parser.add_argument("--dataset", type=str, required=True, help="Explicit dataset file path (no silent fallback)")
    parser.add_argument("--dataset-format", type=str, default=None)
    parser.add_argument("--target-column", type=str, default=None)
    parser.add_argument("--feature-columns", type=str, default=None, help="Comma-separated list of feature columns")
    parser.add_argument("--dropped-columns", type=str, default=None, help="Comma-separated list of columns to drop")
    parser.add_argument("--task-type", type=str, default=None)
    parser.add_argument("--algorithm", type=str, default=None)
    parser.add_argument("--missing-value-rule", type=str, default="drop")
    parser.add_argument("--keep-duplicates", action="store_true")
    parser.add_argument("--min-accuracy", type=float, default=0.80)
    parser.add_argument("--baseline-accuracy", type=float, default=0.0)
    parser.add_argument("--model-version", type=str, default="v1")
    parser.add_argument("--output-dir", type=str, default="artifacts")
    args = parser.parse_args()

    feat_cols = [c.strip() for c in args.feature_columns.split(",") if c.strip()] if args.feature_columns else None
    drop_cols = [c.strip() for c in args.dropped_columns.split(",") if c.strip()] if args.dropped_columns else None

    try:
        metadata, passed = train_model_artifact(
            dataset_path=args.dataset,
            output_dir=args.output_dir,
            target_column=args.target_column,
            feature_columns=feat_cols,
            dropped_columns=drop_cols,
            task_type=args.task_type,
            algorithm=args.algorithm,
            missing_value_rule=args.missing_value_rule,
            remove_duplicates=not args.keep_duplicates,
            min_accuracy=args.min_accuracy,
            baseline_accuracy=args.baseline_accuracy,
            dataset_format=args.dataset_format,
            model_version=args.model_version,
        )
    except Exception as exc:
        print(f"TRAINING FAILED: {exc}", file=sys.stderr)
        sys.exit(2)

    m = metadata["metrics"]
    print(
        f"Task: {m['task_type']} | Algo: {m['algorithm']} | "
        f"{m['primary_metric_name']}={m['primary_metric_value']} | "
        f"Threshold={args.min_accuracy} | Baseline={args.baseline_accuracy}"
    )

    if not passed:
        print("QUALITY GATE FAILED: Model did not beat threshold/baseline.", file=sys.stderr)
        sys.exit(1)

    print("QUALITY GATE PASSED: Model artifact and metadata saved.")


if __name__ == "__main__":
    main()
