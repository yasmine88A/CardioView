"""Adapters for the approved offline protocols and native XGBoost artifact."""

import hashlib
import json
from dataclasses import asdict, dataclass
from logging import getLogger
from pathlib import Path
from threading import Lock

import numpy as np
from xgboost import XGBClassifier
from xgboost.core import XGBoostError

from training.arima import forecast_bpm
from training.trends import CLASSES, FEATURE_NAMES, HISTORY_SAMPLES, causal_features

from .contracts import HORIZON_SECONDS, TREND_DEFINITION, PredictionRequest, PredictionResult

ARIMA_VERSION = "bidmc-arima-v1"
ARIMA_ORDER = (2, 0, 0)
XGBOOST_VERSION = "bidmc-xgboost-v1"
ANALYSIS_DIR = Path(__file__).resolve().parents[1]
MODEL_DIR = ANALYSIS_DIR.parent / "models" / "xgboost" / "bidmc-1.0.0"
XGBOOST_REFERENCE = ANALYSIS_DIR / "training" / "results" / "xgboost-bidmc-1.0.0.json"
LOGGER = getLogger(__name__)
# The offline ARIMA helper sets a warning filter during fitting.
ARIMA_LOCK = Lock()


@dataclass(frozen=True)
class TrendModel:
    classifier: XGBClassifier | None = None
    unavailable_reason: str | None = None


def load_trend_model(model_dir: Path) -> TrendModel:
    try:
        metadata = json.loads((model_dir / "model-parameters.json").read_text(encoding="utf-8"))
        model_bytes = (model_dir / "model.ubj").read_bytes()
    except FileNotFoundError:
        return TrendModel(unavailable_reason="MODEL_FILES_MISSING")
    except (OSError, ValueError):
        return TrendModel(unavailable_reason="MODEL_FILES_UNREADABLE")

    try:
        reference = json.loads(XGBOOST_REFERENCE.read_text(encoding="utf-8"))
        expected = reference["model"]
        if (
            reference["protocol"]["version"] != XGBOOST_VERSION
            or metadata != expected
            or expected["classifier"] != "XGBClassifier"
            or expected["class_codes"] != dict(zip(CLASSES, range(len(CLASSES))))
            or expected["feature_order"] != list(FEATURE_NAMES)
            or expected["history_samples"] != HISTORY_SAMPLES
            or expected["definition"] != asdict(TREND_DEFINITION)
            or expected["parameters"]["objective"] != "multi:softprob"
            or expected["parameters"]["num_class"] != len(CLASSES)
        ):
            return TrendModel(unavailable_reason="MODEL_METADATA_MISMATCH")
        if hashlib.sha256(model_bytes).hexdigest() != expected["model_sha256"]:
            return TrendModel(unavailable_reason="MODEL_CHECKSUM_MISMATCH")
    except (OSError, ValueError, KeyError, TypeError):
        return TrendModel(unavailable_reason="MODEL_REFERENCE_INVALID")

    try:
        classifier = XGBClassifier(n_jobs=1)
        # Load the exact bytes whose checksum was verified.
        classifier.load_model(bytearray(model_bytes))
        booster = classifier.get_booster()
        objective = json.loads(booster.save_config())["learner"]["objective"]["name"]
        if (
            tuple(classifier.classes_) != tuple(range(len(CLASSES)))
            or booster.num_features() != len(FEATURE_NAMES)
            or (booster.feature_names is not None and booster.feature_names != list(FEATURE_NAMES))
            or objective != "multi:softprob"
        ):
            return TrendModel(unavailable_reason="MODEL_SCHEMA_MISMATCH")
    except (XGBoostError, ValueError, KeyError, TypeError):
        return TrendModel(unavailable_reason="MODEL_LOAD_FAILED")

    return TrendModel(classifier=classifier)


def predict_arima(request: PredictionRequest) -> PredictionResult:
    common = dict(model="ARIMA", version=ARIMA_VERSION, forecast_at=request.forecast_at,
                  horizon_seconds=HORIZON_SECONDS)
    history, reason = request.causal_history()
    if history is None:
        return PredictionResult(**common, status="INSUFFICIENT_DATA", reason=reason)
    common["imputed_samples"] = history.filled

    try:
        with ARIMA_LOCK:
            forecast = forecast_bpm(history.bpm, ARIMA_ORDER, HORIZON_SECONDS)
        if forecast.status == "ok" and forecast.bpm is not None:
            return PredictionResult(**common, status="OK", bpm=forecast.bpm)
        if forecast.status == "constant_history":
            return PredictionResult(**common, status="INSUFFICIENT_DATA", reason="CONSTANT_HISTORY")
        return PredictionResult(**common, status="CALCULATION_ERROR", reason=forecast.status.upper())
    except Exception:
        LOGGER.error("Unexpected ARIMA prediction failure")
        return PredictionResult(**common, status="CALCULATION_ERROR", reason="ARIMA_PREDICTION_FAILED")


def predict_trend(request: PredictionRequest, model: TrendModel) -> PredictionResult:
    common = dict(model="XGBoost", version=XGBOOST_VERSION, forecast_at=request.forecast_at,
                  horizon_seconds=HORIZON_SECONDS)
    history, reason = request.causal_history()
    if history is None:
        return PredictionResult(**common, status="INSUFFICIENT_DATA", reason=reason)
    common["imputed_samples"] = history.filled
    if model.classifier is None:
        return PredictionResult(**common, status="MODEL_UNAVAILABLE", reason=model.unavailable_reason)

    try:
        features = np.asarray([causal_features(history.bpm)], dtype=np.float32)
        probabilities = model.classifier.predict_proba(features)
        if (
            probabilities.shape != (1, len(CLASSES))
            or not np.isfinite(probabilities).all()
            or (probabilities < 0).any()
            or (probabilities > 1).any()
            or not np.isclose(probabilities.sum(), 1)
        ):
            return PredictionResult(**common, status="CALCULATION_ERROR", reason="INVALID_PROBABILITIES")
        trend = CLASSES[int(probabilities[0].argmax())]
        return PredictionResult(**common, status="OK", trend=trend)
    except Exception:
        LOGGER.error("Unexpected XGBoost prediction failure")
        return PredictionResult(**common, status="CALCULATION_ERROR", reason="XGBOOST_PREDICTION_FAILED")
