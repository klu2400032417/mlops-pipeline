import os
import joblib
import pandas as pd
from fastapi import FastAPI, HTTPException, Body
from typing import Any

app = FastAPI(title="Project 066 — ML Inference Service", version="1.0.0")

MODEL_PATH = os.getenv("MODEL_PATH", "artifacts/model.joblib")
artifact = None


def load_artifact():
    global artifact
    if os.path.exists(MODEL_PATH):
        artifact = joblib.load(MODEL_PATH)


@app.on_event("startup")
def startup_event():
    load_artifact()


@app.get("/health")
def health():
    return {"status": "UP", "model_loaded": artifact is not None}


@app.post("/predict")
def predict(payload: dict[str, Any] = Body(...)):
    if artifact is None:
        load_artifact()
    if artifact is None:
        raise HTTPException(status_code=503, detail="No trained model artifact loaded")

    model = artifact["model"]
    feature_names = artifact["feature_names"]

    # Support both {"features": {...}, "model_version": "..."} and flat {"sepal length (cm)": 5.1, ...}
    features = payload.get("features") if isinstance(payload.get("features"), dict) else payload
    model_version = payload.get("model_version", "baseline-v1")

    try:
        row = [[float(features[col]) for col in feature_names]]
        df = pd.DataFrame(row, columns=feature_names)
        pred = model.predict(df)[0]
        proba = float(max(model.predict_proba(df)[0])) if hasattr(model, "predict_proba") else 1.0
        return {
            "prediction": pred.item() if hasattr(pred, "item") else pred,
            "confidence": round(proba, 4),
            "model_version": model_version,
        }
    except KeyError as e:
        raise HTTPException(status_code=400, detail=f"Missing required feature: {e}")