from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health_does_not_claim_models_are_ready():
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {
        "status": "UP", "service": "analysis", "modelsReady": False
    }


def test_no_prediction_is_fabricated():
    assert client.post("/predict", json={"bpm": [78, 79]}).status_code == 404
