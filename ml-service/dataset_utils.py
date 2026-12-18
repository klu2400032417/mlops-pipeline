import json
import os
import re
from typing import Any

import numpy as np
import pandas as pd

ALLOWED_EXTENSIONS = {
    ".csv", ".tsv", ".xlsx", ".xls", ".parquet",
    ".json", ".jsonl",
    ".txt", ".md",
    ".ipynb",
}

BLOCKED_MEDIA_EXTENSIONS = {
    ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".webp", ".svg", ".ico", ".tiff", ".tif", ".heic",
    ".mp4", ".mov", ".avi", ".mkv", ".wmv", ".flv", ".webm", ".m4v", ".3gp",
    ".mp3", ".wav", ".ogg", ".flac", ".aac",
    ".exe", ".dll", ".so", ".dylib", ".sh", ".bat", ".cmd", ".ps1", ".js", ".jar", ".zip", ".tar", ".gz",
}

PII_COLUMN_PATTERNS = [
    ("EMAIL", re.compile(r"(e[-_]?mail|mail_addr)", re.I)),
    ("PHONE", re.compile(r"(phone|mobile|tel|contact_num|cell)", re.I)),
    ("SSN_GOV_ID", re.compile(r"(ssn|social_sec|aadhaar|passport|national_id|tax_id|pan_num|license_num)", re.I)),
    ("FINANCIAL", re.compile(r"(credit_?card|card_?num|cvv|iban|bank_?acct|account_?num|routing)", re.I)),
    ("CREDENTIAL", re.compile(r"(password|passwd|secret|token|api_?key)", re.I)),
    ("ADDRESS", re.compile(r"(address|street|zip_?code|postal|home_addr)", re.I)),
    ("IDENTITY", re.compile(r"(full_?name|first_?name|last_?name|dob|birth_?date|date_of_birth|ip_?addr)", re.I)),
]

EMAIL_VALUE_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
PHONE_VALUE_RE = re.compile(r"^\+?\d[\d\-\s\(\)]{7,}\d$")
SSN_VALUE_RE = re.compile(r"^\d{3}-\d{2}-\d{4}$")

RECOMMENDED_MODELS = {
    "CLASSIFICATION": [
        {"id": "RandomForestClassifier", "label": "Random Forest Classifier", "description": "Ensemble tree model, robust to non-linearities and mixed features."},
        {"id": "LogisticRegression", "label": "Logistic Regression", "description": "Fast, interpretable linear baseline classifier."},
        {"id": "GradientBoostingClassifier", "label": "Gradient Boosting Classifier", "description": "High-accuracy sequential boosted trees."},
    ],
    "REGRESSION": [
        {"id": "RandomForestRegressor", "label": "Random Forest Regressor", "description": "Non-linear ensemble regressor with feature importances."},
        {"id": "LinearRegression", "label": "Linear Regression", "description": "Fast, interpretable ordinary least squares baseline."},
        {"id": "GradientBoostingRegressor", "label": "Gradient Boosting Regressor", "description": "Boosted trees tuned for continuous numeric targets."},
    ],
    "TEXT_CLASSIFICATION": [
        {"id": "TfidfLogisticRegression", "label": "TF-IDF + Logistic Regression", "description": "Strong linear text classification pipeline."},
        {"id": "TfidfMultinomialNB", "label": "TF-IDF + Multinomial Naive Bayes", "description": "Lightweight probabilistic text classifier."},
    ],
}


def has_blocked_media_magic_bytes(data: bytes) -> bool:
    if len(data) < 12:
        return False
    if data[:4] == b"\x89PNG":
        return True
    if data[:3] == b"\xff\xd8\xff":
        return True
    if data[:4] == b"GIF8":
        return True
    if data[:2] == b"BM":
        return True
    if data[:4] == b"RIFF":
        return True
    if data[4:8] == b"ftyp":
        return True
    if data[:4] == b"\x1a\x45\xdf\xa3":
        return True
    return False


def validate_dataset_filename_and_bytes(filename: str, content: bytes | None = None) -> str:
    ext = os.path.splitext(filename or "")[1].lower()
    if ext in BLOCKED_MEDIA_EXTENSIONS:
        raise ValueError(
            f"Unsupported media or executable file type '{ext}'. Image, video, audio, and executable files are strictly blocked."
        )
    if ext not in ALLOWED_EXTENSIONS:
        raise ValueError(
            f"Unsupported dataset format '{ext}'. Allowed formats: {', '.join(sorted(ALLOWED_EXTENSIONS))}"
        )
    if content is not None:
        if len(content) == 0:
            raise ValueError("Uploaded dataset file is empty.")
        if has_blocked_media_magic_bytes(content):
            raise ValueError("File content signature matches a blocked image, video, or audio format.")
    return ext


def _parse_text_file(path: str) -> pd.DataFrame:
    with open(path, "r", encoding="utf-8", errors="replace") as f:
        lines = [line.strip() for line in f if line.strip()]
    if not lines:
        raise ValueError("Text/Markdown file contains no non-empty lines.")
    # Support optional "label\ttext" or "label|text" formatted lines for supervised NLP
    if all("\t" in line for line in lines[: min(5, len(lines))]):
        rows = [line.split("\t", 1) for line in lines if "\t" in line]
        return pd.DataFrame(rows, columns=["label", "text"])
    if all("|" in line for line in lines[: min(5, len(lines))]):
        rows = [line.split("|", 1) for line in lines if "|" in line]
        return pd.DataFrame(rows, columns=["label", "text"])
    return pd.DataFrame({"text": lines})


def _parse_notebook_file(path: str) -> pd.DataFrame:
    """Safely parse .ipynb JSON without executing any code cells."""
    with open(path, "r", encoding="utf-8") as f:
        nb = json.load(f)
    if not isinstance(nb, dict) or "cells" not in nb or not isinstance(nb["cells"], list):
        raise ValueError("Invalid .ipynb notebook JSON: missing 'cells' array.")
    rows: list[dict[str, Any]] = []
    for idx, cell in enumerate(nb["cells"]):
        if not isinstance(cell, dict):
            continue
        cell_type = str(cell.get("cell_type", "unknown"))
        src = cell.get("source", [])
        text = "".join(src) if isinstance(src, list) else str(src)
        text = text.strip()
        if text:
            rows.append({
                "cell_index": idx,
                "cell_type": cell_type,
                "text": text,
                "source_char_len": len(text),
            })
    if not rows:
        raise ValueError("Notebook contains no readable markdown or code text cells.")
    return pd.DataFrame(rows)


def load_dataframe(path: str, file_format: str | None = None) -> tuple[pd.DataFrame, str]:
    if not path or not os.path.exists(path):
        raise FileNotFoundError(
            f"Dataset file not found at path '{path}'. Silent fallback datasets are disabled."
        )
    ext = ("." + file_format.lstrip(".").lower()) if file_format else os.path.splitext(path)[1].lower()
    if ext in BLOCKED_MEDIA_EXTENSIONS:
        raise ValueError(f"Blocked file format '{ext}'. Images, videos, and executables are not allowed.")
    if ext not in ALLOWED_EXTENSIONS:
        raise ValueError(f"Unsupported dataset format '{ext}'.")

    try:
        if ext == ".csv":
            df = pd.read_csv(path)
        elif ext == ".tsv":
            df = pd.read_csv(path, sep="\t")
        elif ext in (".xlsx", ".xls"):
            df = pd.read_excel(path)
        elif ext == ".parquet":
            df = pd.read_parquet(path)
        elif ext == ".json":
            with open(path, "r", encoding="utf-8") as f:
                parsed = json.load(f)
            if isinstance(parsed, list):
                df = pd.json_normalize(parsed)
            elif isinstance(parsed, dict):
                # Support {"data": [...]} or {"records": [...]} wrappers
                list_key = next((k for k, v in parsed.items() if isinstance(v, list)), None)
                if list_key:
                    df = pd.json_normalize(parsed[list_key])
                else:
                    df = pd.json_normalize([parsed])
            else:
                raise ValueError("JSON file must contain an object or array of records.")
        elif ext == ".jsonl":
            df = pd.read_json(path, lines=True)
        elif ext in (".txt", ".md"):
            df = _parse_text_file(path)
        elif ext == ".ipynb":
            df = _parse_notebook_file(path)
        else:
            raise ValueError(f"Unsupported dataset format '{ext}'.")
    except ValueError:
        raise
    except Exception as exc:
        raise ValueError(f"Failed to parse '{ext}' dataset: {exc}") from exc

    if df.empty or len(df.columns) == 0:
        raise ValueError("Parsed dataset is empty or has no columns.")
    df.columns = [str(c).strip() for c in df.columns]
    return df, ext.lstrip(".")


def detect_pii_warnings(df: pd.DataFrame) -> list[dict[str, str]]:
    warnings: list[dict[str, str]] = []
    sample_df = df.head(50)
    for col in df.columns:
        col_str = str(col)
        matched = False
        for category, pattern in PII_COLUMN_PATTERNS:
            if pattern.search(col_str):
                warnings.append({
                    "column": col_str,
                    "category": category,
                    "reason": f"Column name '{col_str}' matches sensitive pattern ({category}). Confirm de-identification or drop before training.",
                })
                matched = True
                break
        if matched:
            continue
        if df[col].dtype == object:
            vals = sample_df[col].dropna().astype(str).head(25)
            if vals.empty:
                continue
            if vals.apply(lambda v: bool(EMAIL_VALUE_RE.match(v.strip()))).mean() >= 0.4:
                warnings.append({"column": col_str, "category": "EMAIL", "reason": f"Values in '{col_str}' resemble email addresses."})
            elif vals.apply(lambda v: bool(SSN_VALUE_RE.match(v.strip()))).mean() >= 0.4:
                warnings.append({"column": col_str, "category": "SSN_GOV_ID", "reason": f"Values in '{col_str}' resemble SSNs."})
            elif vals.apply(lambda v: bool(PHONE_VALUE_RE.match(v.strip()))).mean() >= 0.5:
                warnings.append({"column": col_str, "category": "PHONE", "reason": f"Values in '{col_str}' resemble phone numbers."})
    return warnings


def infer_task_type(df: pd.DataFrame, target_column: str | None = None, file_format: str | None = None) -> str:
    fmt = (file_format or "").lower().lstrip(".")
    if fmt in ("txt", "md", "ipynb"):
        return "TEXT_CLASSIFICATION"

    col = target_column if (target_column and target_column in df.columns) else df.columns[-1]
    feature_cols = [c for c in df.columns if c != col]
    # Detect text classification if there's a dominant long-string feature column
    text_cols = []
    for c in feature_cols:
        if df[c].dtype == object:
            mean_len = df[c].dropna().astype(str).str.len().mean()
            if pd.notna(mean_len) and mean_len >= 40:
                text_cols.append(c)
    if text_cols and len(text_cols) == len(feature_cols):
        return "TEXT_CLASSIFICATION"

    y = df[col].dropna()
    if y.empty:
        return "CLASSIFICATION"
    if pd.api.types.is_bool_dtype(y) or pd.api.types.is_object_dtype(y) or isinstance(y.dtype, pd.CategoricalDtype):
        return "CLASSIFICATION"
    if pd.api.types.is_numeric_dtype(y):
        unique_count = y.nunique()
        if unique_count <= 20 and unique_count / max(len(y), 1) <= 0.25:
            return "CLASSIFICATION"
        return "REGRESSION"
    return "CLASSIFICATION"


def _json_safe(val: Any) -> Any:
    if val is None or (isinstance(val, float) and (np.isnan(val) or np.isinf(val))):
        return None
    if isinstance(val, (np.integer,)):
        return int(val)
    if isinstance(val, (np.floating,)):
        return round(float(val), 6)
    if isinstance(val, (np.bool_,)):
        return bool(val)
    if isinstance(val, (pd.Timestamp,)):
        return val.isoformat()
    return val


def build_schema_report(df: pd.DataFrame, file_format: str, target_column: str | None = None) -> dict[str, Any]:
    columns_info = []
    for col in df.columns:
        series = df[col]
        is_num = pd.api.types.is_numeric_dtype(series)
        missing = int(series.isna().sum())
        nunique = int(series.nunique(dropna=True))
        entry: dict[str, Any] = {
            "name": col,
            "dtype": str(series.dtype),
            "logical_type": "numeric" if is_num else (
                "text" if (series.dropna().astype(str).str.len().mean() or 0) >= 40 else "categorical"
            ),
            "missing_count": missing,
            "unique_count": nunique,
            "sample_values": [_json_safe(v) for v in series.dropna().unique()[:5].tolist()],
        }
        if is_num and series.dropna().shape[0] > 0:
            s_clean = pd.to_numeric(series, errors="coerce").dropna()
            if not s_clean.empty:
                entry["stats"] = {
                    "min": _json_safe(s_clean.min()),
                    "max": _json_safe(s_clean.max()),
                    "mean": _json_safe(s_clean.mean()),
                    "std": _json_safe(s_clean.std(ddof=0)),
                }
        columns_info.append(entry)

    duplicate_count = int(df.duplicated().sum())
    pii_warnings = detect_pii_warnings(df)
    default_target = target_column if (target_column and target_column in df.columns) else df.columns[-1]
    task_type = infer_task_type(df, default_target, file_format)

    preview_records = [
        {k: _json_safe(v) for k, v in row.items()}
        for row in df.head(20).to_dict(orient="records")
    ]

    return {
        "dataset_format": file_format,
        "row_count": int(len(df)),
        "column_count": int(len(df.columns)),
        "duplicate_count": duplicate_count,
        "columns": columns_info,
        "pii_warnings": pii_warnings,
        "suggested_target": default_target,
        "task_type": task_type,
        "recommended_models": RECOMMENDED_MODELS.get(task_type, RECOMMENDED_MODELS["CLASSIFICATION"]),
        "preview": preview_records,
    }
