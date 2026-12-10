"""CardioView's experimental analysis API."""

from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from .contracts import InvalidRequest, PredictionRequest, PredictionResult, ValidationIssue
from .inference import (
    ARIMA_VERSION, MODEL_DIR, XGBOOST_VERSION, load_trend_model, predict_arima, predict_trend,
)

PREDICTION_RESPONSES = {
    422: {"model": InvalidRequest, "description": "Invalid prediction request"},
    500: {"model": PredictionResult, "description": "Prediction calculation failed"},
}

VALIDATION_REASONS = {"FUTURE_MEASUREMENT", "OUTSIDE_HISTORY", "TIMESTAMPS_NOT_INCREASING"}


def create_app(model_dir: Path = MODEL_DIR) -> FastAPI:
    @asynccontextmanager
    async def lifespan(application: FastAPI):
        application.state.trend_model = load_trend_model(model_dir)
        yield

    application = FastAPI(
        title="CardioView Analysis",
        version="0.2.0",
        description="Prévisions BPM et tendances expérimentales. Aucun diagnostic médical.",
        lifespan=lifespan,
    )

    @application.exception_handler(RequestValidationError)
    async def invalid_request(_: Request, exc: RequestValidationError) -> JSONResponse:
        # Never echo the submitted values, including invalid non-finite numbers.
        errors = [
            ValidationIssue(location=list(error["loc"]), code=error["type"])
            for error in exc.errors()
        ]
        reason = next((error.code for error in errors if error.code in VALIDATION_REASONS), "INVALID_INPUT")
        body = InvalidRequest(reason=reason, errors=errors)
        return JSONResponse(status_code=422, content=body.model_dump())

    @application.get("/health", tags=["technical"])
    def health(request: Request):
        trend_model = request.app.state.trend_model
        xgboost_ready = trend_model.classifier is not None
        return {
            "status": "UP",
            "service": "analysis",
            "modelsReady": xgboost_ready,
            "models": {
                "ARIMA": {"ready": True, "version": ARIMA_VERSION},
                "XGBoost": {
                    "ready": xgboost_ready,
                    "version": XGBOOST_VERSION,
                    "reason": trend_model.unavailable_reason,
                },
            },
        }

    @application.post("/predict/arima", tags=["prediction"], responses=PREDICTION_RESPONSES)
    def arima(payload: PredictionRequest, response: Response) -> PredictionResult:
        result = predict_arima(payload)
        if result.status == "CALCULATION_ERROR":
            response.status_code = 500
        return result

    @application.post(
        "/predict/xgboost",
        tags=["prediction"],
        responses={
            **PREDICTION_RESPONSES,
            503: {"model": PredictionResult, "description": "XGBoost model not available"},
        },
    )
    def xgboost(payload: PredictionRequest, request: Request, response: Response) -> PredictionResult:
        result = predict_trend(payload, request.app.state.trend_model)
        if result.status == "MODEL_UNAVAILABLE":
            response.status_code = 503
        elif result.status == "CALCULATION_ERROR":
            response.status_code = 500
        return result

    return application


app = create_app()
