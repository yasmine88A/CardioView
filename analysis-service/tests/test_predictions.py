import json
from random import Random
from types import SimpleNamespace

import numpy as np
import pytest
from fastapi.testclient import TestClient

from app import inference
from app.contracts import PredictionRequest
from app.main import create_app
from training.arima import Forecast, forecast_bpm
from training.series import read_history
from training.trends import CLASSES, causal_features


@pytest.fixture
def payload():
    rng = Random(9)
    values = [72.0]
    for _ in range(59):
        values.append(72 + 0.65 * (values[-1] - 72) + rng.gauss(0, 1.5))
    return {
        "forecast_at": 159,
        "horizon_seconds": 10,
        "measurements": [
            {"elapsed_seconds": second, "bpm": value}
            for second, value in enumerate(values, start=100)
        ],
    }


@pytest.fixture
def client(tmp_path):
    with TestClient(create_app(tmp_path)) as test_client:
        yield test_client


def test_arima_matches_offline_forecast(client, payload):
    response = client.post("/predict/arima", json=payload)
    expected = forecast_bpm([point["bpm"] for point in payload["measurements"]], (2, 0, 0), 10)
    assert expected.status == "ok"
    assert response.status_code == 200
    assert response.json() == {
        "model": "ARIMA",
        "version": "bidmc-arima-v1",
        "forecast_at": 159,
        "horizon_seconds": 10,
        "status": "OK",
        "reason": None,
        "bpm": pytest.approx(expected.bpm),
        "trend": None,
        "imputed_samples": 0,
        "experimental": True,
    }


def test_causal_gap_filling_matches_offline_protocol(client, payload, monkeypatch):
    # One null and one omitted second form a single tolerated gap.
    payload["measurements"][10]["bpm"] = None
    del payload["measurements"][11]
    observed = {
        point["elapsed_seconds"]: point["bpm"]
        for point in payload["measurements"]
        if point["bpm"] is not None
    }
    expected = read_history(SimpleNamespace(observed=observed), 159, 60, 2)
    assert expected.filled == 2

    def check_history(bpm, order, horizon):
        assert bpm == expected.bpm
        assert bpm[9] == bpm[10] == bpm[11]
        assert order == (2, 0, 0)
        assert horizon == 10
        return Forecast("ok", 73.0)

    monkeypatch.setattr(inference, "forecast_bpm", check_history)
    response = client.post("/predict/arima", json=payload)
    assert response.status_code == 200
    assert response.json()["imputed_samples"] == 2


@pytest.mark.parametrize("route", ["arima", "xgboost"])
@pytest.mark.parametrize(("missing", "reason"), [
    ([0], "HISTORY_BOUNDARY_MISSING"),
    ([59], "HISTORY_BOUNDARY_MISSING"),
    ([10, 11, 12], "HISTORY_GAP_TOO_LONG"),
    (list(range(60)), "HISTORY_BOUNDARY_MISSING"),
])
def test_insufficient_data(client, payload, route, missing, reason):
    for index in missing:
        payload["measurements"][index]["bpm"] = None
    response = client.post(f"/predict/{route}", json=payload)
    assert response.status_code == 200
    assert response.json()["status"] == "INSUFFICIENT_DATA"
    assert response.json()["reason"] == reason
    assert response.json()["bpm"] is None
    assert response.json()["trend"] is None


def test_short_history_with_valid_timestamps(client):
    response = client.post("/predict/arima", json={
        "forecast_at": 0, "measurements": [{"elapsed_seconds": 0, "bpm": 72}],
    })
    assert response.status_code == 200
    assert response.json()["reason"] == "HISTORY_BOUNDARY_MISSING"


def test_constant_history_is_explicit_for_arima(client, payload):
    for point in payload["measurements"]:
        point["bpm"] = 72
    response = client.post("/predict/arima", json=payload)
    assert response.status_code == 200
    assert response.json()["status"] == "INSUFFICIENT_DATA"
    assert response.json()["reason"] == "CONSTANT_HISTORY"


@pytest.mark.parametrize("route", ["arima", "xgboost"])
@pytest.mark.parametrize(("change", "reason"), [
    ("future", "FUTURE_MEASUREMENT"),
    ("too_old", "OUTSIDE_HISTORY"),
    ("duplicate", "TIMESTAMPS_NOT_INCREASING"),
    ("unordered", "TIMESTAMPS_NOT_INCREASING"),
])
def test_rejects_invalid_timestamps_before_prediction(client, payload, monkeypatch, route, change, reason):
    def unexpected_prediction(*args):
        pytest.fail("Malformed history reached a model")

    monkeypatch.setattr("app.main.predict_arima", unexpected_prediction)
    monkeypatch.setattr("app.main.predict_trend", unexpected_prediction)
    points = payload["measurements"]
    if change == "future":
        points[-1]["elapsed_seconds"] += 1
    elif change == "too_old":
        points[0]["elapsed_seconds"] -= 1
    elif change == "duplicate":
        points[1]["elapsed_seconds"] = points[0]["elapsed_seconds"]
    else:
        points[0], points[1] = points[1], points[0]
    response = client.post(f"/predict/{route}", json=payload)
    assert response.status_code == 422
    assert response.json()["status"] == "INVALID_REQUEST"
    assert response.json()["reason"] == reason
    assert response.json()["errors"] == [{"location": ["body"], "code": reason}]


@pytest.mark.parametrize("bpm", [False, "75", 0, -3, 1e39])
def test_rejects_invalid_bpm(client, payload, bpm):
    payload["measurements"][0]["bpm"] = bpm
    response = client.post("/predict/arima", json=payload)
    assert response.status_code == 422
    assert response.json()["status"] == "INVALID_REQUEST"


@pytest.mark.parametrize("literal", ["NaN", "Infinity", "-Infinity", "1e400"])
def test_nonfinite_bpm_returns_serializable_error(client, literal):
    response = client.post(
        "/predict/xgboost",
        content='{"forecast_at": 0, "measurements": [{"elapsed_seconds": 0, "bpm": ' + literal + "}]}",
        headers={"Content-Type": "application/json"},
    )
    assert response.status_code == 422
    assert "input" not in response.json()["errors"][0]
    assert literal not in response.text


@pytest.mark.parametrize(("field", "value"), [
    ("forecast_at", "159"), ("forecast_at", 159.0), ("forecast_at", -1), ("forecast_at", True),
    ("horizon_seconds", 9), ("horizon_seconds", 10.0), ("horizon_seconds", "10"),
    ("future_bpm", 95),
])
def test_rejects_invalid_parameters(client, payload, field, value):
    payload[field] = value
    assert client.post("/predict/xgboost", json=payload).status_code == 422


def test_rejects_fractional_measurement_timestamp(client, payload):
    payload["measurements"][0]["elapsed_seconds"] = 100.5
    assert client.post("/predict/arima", json=payload).status_code == 422


def test_rejects_oversized_window(client, payload):
    payload["measurements"].append({"elapsed_seconds": 160, "bpm": 82})
    assert client.post("/predict/arima", json=payload).status_code == 422


def test_xgboost_missing_files_returns_unavailable(client, payload):
    response = client.post("/predict/xgboost", json=payload)
    assert response.status_code == 503
    assert response.json()["status"] == "MODEL_UNAVAILABLE"
    assert response.json()["reason"] == "MODEL_FILES_MISSING"
    assert response.json()["trend"] is None


@pytest.mark.parametrize(("change", "reason"), [
    ("checksum", "MODEL_CHECKSUM_MISMATCH"),
    ("feature_order", "MODEL_METADATA_MISMATCH"),
    ("class_codes", "MODEL_METADATA_MISMATCH"),
    ("definition", "MODEL_METADATA_MISMATCH"),
    ("invalid_json", "MODEL_FILES_UNREADABLE"),
])
def test_xgboost_rejects_corrupt_artifacts_before_native_load(tmp_path, monkeypatch, change, reason):
    def unexpected_loader(*args, **kwargs):
        pytest.fail("Unverified model reached XGBoost")

    monkeypatch.setattr(inference, "XGBClassifier", unexpected_loader)
    metadata = json.loads(inference.XGBOOST_REFERENCE.read_text(encoding="utf-8"))["model"]
    if change == "feature_order":
        metadata["feature_order"].reverse()
    elif change == "class_codes":
        metadata["class_codes"]["STABLE"] = 2
    elif change == "definition":
        metadata["definition"]["horizon_seconds"] = 15
    (tmp_path / "model-parameters.json").write_text(
        "invalid JSON" if change == "invalid_json" else json.dumps(metadata), encoding="utf-8",
    )
    (tmp_path / "model.ubj").write_bytes(b"invalid model")
    assert inference.load_trend_model(tmp_path).unavailable_reason == reason


def test_xgboost_loads_approved_model_and_matches_direct_classifier(payload):
    if not all((inference.MODEL_DIR / name).is_file() for name in ("model.ubj", "model-parameters.json")):
        pytest.skip("Local XGBoost reference artifact is not installed")

    with TestClient(create_app()) as client:
        health = client.get("/health").json()
        assert health["modelsReady"] is True
        assert health["models"]["XGBoost"]["ready"] is True
        model = client.app.state.trend_model.classifier
        request = PredictionRequest.model_validate(payload)
        history, _ = request.causal_history()
        expected = CLASSES[int(model.predict(np.asarray([causal_features(history.bpm)], dtype=np.float32))[0])]
        response = client.post("/predict/xgboost", json=payload)

    assert response.status_code == 200
    assert response.json() == {
        "model": "XGBoost",
        "version": "bidmc-xgboost-v1",
        "forecast_at": 159,
        "horizon_seconds": 10,
        "status": "OK",
        "reason": None,
        "bpm": None,
        "trend": expected,
        "imputed_samples": 0,
        "experimental": True,
    }


def test_arima_nonconvergence_returns_calculation_error(client, payload, monkeypatch):
    monkeypatch.setattr(inference, "forecast_bpm", lambda *args: Forecast("non_converged"))
    response = client.post("/predict/arima", json=payload)
    assert response.status_code == 500
    assert response.json()["status"] == "CALCULATION_ERROR"
    assert response.json()["reason"] == "NON_CONVERGED"
    assert response.json()["bpm"] is None


@pytest.mark.parametrize(("probabilities", "reason"), [
    (None, "XGBOOST_PREDICTION_FAILED"),
    ([[0.1, 0.2]], "INVALID_PROBABILITIES"),
    ([[0.2, np.nan, 0.8]], "INVALID_PROBABILITIES"),
    ([[0.1, 0.1, 0.1]], "INVALID_PROBABILITIES"),
])
def test_xgboost_calculation_failure_is_structured(client, payload, probabilities, reason):
    def predict_proba(features):
        assert features.shape == (1, len(inference.FEATURE_NAMES))
        if probabilities is None:
            raise RuntimeError("execution failed")
        return np.asarray(probabilities)

    client.app.state.trend_model = inference.TrendModel(
        classifier=SimpleNamespace(predict_proba=predict_proba),
    )
    response = client.post("/predict/xgboost", json=payload)
    assert response.status_code == 500
    assert response.json()["status"] == "CALCULATION_ERROR"
    assert response.json()["reason"] == reason
    assert response.json()["trend"] is None
