from typing import Any

import numpy as np
import pandas as pd


def compute_drift_warnings(
    features: dict[str, Any],
    training_stats: dict[str, Any] | None,
    zscore_threshold: float = 3.0,
) -> list[dict[str, Any]]:
    warnings: list[dict[str, Any]] = []
    if not training_stats:
        return warnings

    for feat, stat in training_stats.items():
        if feat not in features or features[feat] is None:
            continue
        val = features[feat]
        ftype = stat.get("type", "numeric")

        if ftype == "numeric":
            try:
                num = float(val)
            except (TypeError, ValueError):
                continue
            fmin = float(stat.get("min", 0.0))
            fmax = float(stat.get("max", 0.0))
            mean = float(stat.get("mean", 0.0))
            std = float(stat.get("std", 0.0))
            q1 = float(stat.get("q1", fmin))
            q3 = float(stat.get("q3", fmax))
            iqr = float(stat.get("iqr", 0.0))

            span = max(fmax - fmin, 1e-9)
            if num < fmin or num > fmax:
                overshoot = max(fmin - num, num - fmax) / span
                severity = "HIGH" if overshoot > 0.5 else "MEDIUM"
                warnings.append({
                    "feature": feat,
                    "drift_type": "OUT_OF_RANGE",
                    "severity": severity,
                    "observed_value": str(round(num, 4)),
                    "expected_range": f"[{fmin}, {fmax}]",
                    "message": f"Warning: incoming feature '{feat}' ({round(num, 4)}) is outside the training range [{fmin}, {fmax}].",
                })
                continue

            if std > 1e-9:
                z = abs(num - mean) / std
                if z > zscore_threshold:
                    warnings.append({
                        "feature": feat,
                        "drift_type": "Z_SCORE",
                        "severity": "HIGH" if z > zscore_threshold + 1.5 else "MEDIUM",
                        "observed_value": str(round(num, 4)),
                        "expected_range": f"mean={mean}, std={std} (|z| <= {zscore_threshold})",
                        "message": f"Warning: feature '{feat}' ({round(num, 4)}) is {round(z, 2)} standard deviations from training mean ({mean}).",
                    })
                    continue

            if iqr > 1e-9:
                lo = q1 - 1.5 * iqr
                hi = q3 + 1.5 * iqr
                if num < lo or num > hi:
                    warnings.append({
                        "feature": feat,
                        "drift_type": "IQR_OUTLIER",
                        "severity": "LOW",
                        "observed_value": str(round(num, 4)),
                        "expected_range": f"[{round(lo, 4)}, {round(hi, 4)}]",
                        "message": f"Notice: feature '{feat}' ({round(num, 4)}) is outside typical IQR bounds [{round(lo, 4)}, {round(hi, 4)}].",
                    })

        elif ftype == "categorical":
            known = set(str(c) for c in (stat.get("categories") or []))
            if known and str(val) not in known:
                warnings.append({
                    "feature": feat,
                    "drift_type": "UNSEEN_CATEGORY",
                    "severity": "MEDIUM",
                    "observed_value": str(val),
                    "expected_range": f"Known values: {', '.join(sorted(list(known))[:8])}",
                    "message": f"Warning: unseen category '{val}' for feature '{feat}'.",
                })

    return warnings


def _scalar_prediction(model: Any, df: pd.DataFrame, is_text: bool = False) -> float:
    if is_text:
        col = df.columns[0]
        if hasattr(model, "predict_proba"):
            return float(np.max(model.predict_proba(df[col].astype(str))[0]))
        return float(model.predict(df[col].astype(str))[0])
    if hasattr(model, "predict_proba"):
        return float(np.max(model.predict_proba(df)[0]))
    try:
        return float(model.predict(df)[0])
    except Exception:
        return float(model.predict(df.values)[0])


def compute_explanations(
    model: Any,
    artifact_format: str,
    features: dict[str, Any],
    feature_names: list[str],
    feature_types: dict[str, str],
    training_stats: dict[str, Any] | None,
    task_type: str,
) -> dict[str, Any]:
    """Compute top contributing features with lightweight perturbation or linear/importance fallback."""
    contributions: list[dict[str, Any]] = []
    method = "local_perturbation"

    if task_type == "TEXT_CLASSIFICATION":
        text_col = feature_names[0]
        raw_text = str(features.get(text_col, ""))
        try:
            vec = model.named_steps.get("tfidf")
            clf = model.named_steps.get("model")
            if vec is not None and clf is not None and hasattr(clf, "coef_"):
                X_vec = vec.transform([raw_text]).toarray()[0]
                vocab = vec.get_feature_names_out()
                coefs = clf.coef_[0] if clf.coef_.shape[0] == 1 else clf.coef_[np.argmax(clf.predict_proba(vec.transform([raw_text]))[0])]
                active_idx = np.where(X_vec > 0)[0]
                for idx in active_idx:
                    score = float(X_vec[idx] * coefs[idx])
                    contributions.append({
                        "feature": str(vocab[idx]),
                        "value": round(float(X_vec[idx]), 4),
                        "contribution": round(score, 4),
                        "direction": "positive" if score >= 0 else "negative",
                    })
                method = "tfidf_linear_coef"
            elif vec is not None and clf is not None and hasattr(clf, "feature_log_prob_"):
                X_vec = vec.transform([raw_text]).toarray()[0]
                vocab = vec.get_feature_names_out()
                pred_idx = int(np.argmax(clf.predict_proba(vec.transform([raw_text]))[0]))
                weights = clf.feature_log_prob_[pred_idx] - clf.feature_log_prob_.mean(axis=0)
                active_idx = np.where(X_vec > 0)[0]
                for idx in active_idx:
                    score = float(X_vec[idx] * weights[idx])
                    contributions.append({
                        "feature": str(vocab[idx]),
                        "value": round(float(X_vec[idx]), 4),
                        "contribution": round(score, 4),
                        "direction": "positive" if score >= 0 else "negative",
                    })
                method = "tfidf_log_prob_delta"
        except Exception:
            pass
        contributions.sort(key=lambda c: abs(c["contribution"]), reverse=True)
        return {"method": method, "contributions": contributions[:8]}

    if artifact_format == "onnx":
        method = "onnx_ablation"
        try:
            input_name = model.get_inputs()[0].name
            base_vals = np.array([[float(features.get(c, 0.0)) for c in feature_names]], dtype=np.float32)
            base_out = model.run(None, {input_name: base_vals})[0]
            base_score = float(np.ravel(base_out)[0])
            for i, col in enumerate(feature_names):
                alt = base_vals.copy()
                ref = float((training_stats or {}).get(col, {}).get("mean", 0.0))
                alt[0, i] = ref
                alt_out = model.run(None, {input_name: alt})[0]
                delta = base_score - float(np.ravel(alt_out)[0])
                contributions.append({
                    "feature": col,
                    "value": round(float(base_vals[0, i]), 4),
                    "contribution": round(delta, 4),
                    "direction": "positive" if delta >= 0 else "negative",
                })
        except Exception:
            pass
        contributions.sort(key=lambda c: abs(c["contribution"]), reverse=True)
        return {"method": method, "contributions": contributions[:8]}

    # Joblib / scikit-learn pipeline: local perturbation around training mean/mode
    try:
        base_row = {col: features.get(col) for col in feature_names}
        base_df = pd.DataFrame([base_row], columns=feature_names)
        base_score = _scalar_prediction(model, base_df)

        for col in feature_names:
            alt_row = dict(base_row)
            stat = (training_stats or {}).get(col, {})
            if feature_types.get(col, "numeric") == "numeric":
                alt_row[col] = stat.get("mean", 0.0)
            else:
                cats = stat.get("categories") or []
                alt_row[col] = cats[0] if cats else ""
            alt_df = pd.DataFrame([alt_row], columns=feature_names)
            delta = base_score - _scalar_prediction(model, alt_df)
            contributions.append({
                "feature": col,
                "value": base_row[col],
                "contribution": round(float(delta), 4),
                "direction": "positive" if delta >= 0 else "negative",
            })

        # If all deltas are ~0 (e.g. saturated RF probability), fall back to global feature importances
        if contributions and all(abs(c["contribution"]) < 1e-6 for c in contributions):
            est = model.named_steps.get("model") if hasattr(model, "named_steps") else model
            if hasattr(est, "feature_importances_"):
                imps = est.feature_importances_
                method = "feature_importance"
                contributions = []
                for i, col in enumerate(feature_names):
                    imp = float(imps[i]) if i < len(imps) else 0.0
                    contributions.append({
                        "feature": col,
                        "value": base_row[col],
                        "contribution": round(imp, 4),
                        "direction": "positive",
                    })
    except Exception:
        pass

    contributions.sort(key=lambda c: abs(c["contribution"]), reverse=True)
    return {"method": method, "contributions": contributions[:8]}
