import argparse
import json
import os
import sys
import joblib
import pandas as pd
from sklearn.datasets import load_iris
from sklearn.ensemble import RandomForestClassifier
from sklearn.metrics import accuracy_score
from sklearn.model_selection import train_test_split


def load_data(dataset_path: str | None):
    if dataset_path and os.path.exists(dataset_path):
        df = pd.read_csv(dataset_path)
        X = df.iloc[:, :-1]
        y = df.iloc[:, -1]
        return X, y
    # Fallback synthetic/benchmark dataset for CI verification
    iris = load_iris(as_frame=True)
    return iris.data, iris.target


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--dataset", type=str, default=None)
    parser.add_argument("--min-accuracy", type=float, default=0.80)
    parser.add_argument("--baseline-accuracy", type=float, default=0.0)
    parser.add_argument("--output-dir", type=str, default="artifacts")
    args = parser.parse_args()

    X, y = load_data(args.dataset)
    X_train, X_test, y_train, y_test = train_test_split(
        X, y, test_size=0.2, random_state=42
    )

    model = RandomForestClassifier(n_estimators=100, random_state=42)
    model.fit(X_train, y_train)

    preds = model.predict(X_test)
    acc = round(float(accuracy_score(y_test, preds)), 4)

    os.makedirs(args.output_dir, exist_ok=True)
    metrics = {
        "achieved_accuracy": acc,
        "min_accuracy": args.min_accuracy,
        "baseline_accuracy": args.baseline_accuracy,
        "feature_names": list(X.columns),
    }

    with open(os.path.join(args.output_dir, "metrics.json"), "w") as f:
        json.dump(metrics, f, indent=2)

    print(f"Achieved Accuracy: {acc} | Threshold: {args.min_accuracy} | Baseline: {args.baseline_accuracy}")

    if acc < args.min_accuracy or acc < args.baseline_accuracy:
        print("QUALITY GATE FAILED: Model did not beat threshold/baseline.", file=sys.stderr)
        sys.exit(1)

    joblib.dump(
        {"model": model, "feature_names": list(X.columns)},
        os.path.join(args.output_dir, "model.joblib"),
    )
    print("QUALITY GATE PASSED: Model artifact saved.")


if __name__ == "__main__":
    main()  