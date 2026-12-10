from fastapi.testclient import TestClient

from app.main import create_app


def test_health_reports_missing_xgboost_without_disabling_arima(tmp_path):
    with TestClient(create_app(tmp_path)) as client:
        response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {
        "status": "UP",
        "service": "analysis",
        "modelsReady": False,
        "models": {
            "ARIMA": {"ready": True, "version": "bidmc-arima-v1"},
            "XGBoost": {
                "ready": False,
                "version": "bidmc-xgboost-v1",
                "reason": "MODEL_FILES_MISSING",
            },
        },
    }


def test_only_explicit_model_routes_are_available(tmp_path):
    with TestClient(create_app(tmp_path)) as client:
        assert client.post("/predict", json={"bpm": [78, 79]}).status_code == 404
        paths = client.get("/openapi.json").json()["paths"]
    assert paths["/predict/arima"]["post"]["responses"]["422"]["content"]["application/json"][
        "schema"
    ] == {"$ref": "#/components/schemas/InvalidRequest"}
    assert "503" in paths["/predict/xgboost"]["post"]["responses"]
