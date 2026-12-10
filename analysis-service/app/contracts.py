"""HTTP contract for causal BPM analysis."""

from typing import Annotated, Literal, Self

from pydantic import BaseModel, ConfigDict, Field, model_validator
from pydantic_core import PydanticCustomError

from training.series import History
from training.trends import HISTORY_SAMPLES, MAX_GAP_SECONDS, TrendDefinition

TREND_DEFINITION = TrendDefinition()
HORIZON_SECONDS = TREND_DEFINITION.horizon_seconds

# Stay within the exact integer range of JSON clients and XGBoost's float32 input.
Second = Annotated[int, Field(ge=0, le=2**53 - 1)]
Bpm = Annotated[float, Field(gt=0, le=3.4028234663852886e38, allow_inf_nan=False)]
Horizon = Annotated[int, Field(ge=HORIZON_SECONDS, le=HORIZON_SECONDS)]
Trend = Literal["BAISSE", "STABLE", "HAUSSE"]


class Measurement(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    elapsed_seconds: Second
    bpm: Bpm | None


class PredictionRequest(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    forecast_at: Second
    horizon_seconds: Horizon = HORIZON_SECONDS
    measurements: Annotated[list[Measurement], Field(max_length=HISTORY_SAMPLES)]

    @model_validator(mode="after")
    def validate_timestamps(self) -> Self:
        first_second = self.forecast_at - HISTORY_SAMPLES + 1
        previous = -1
        for point in self.measurements:
            second = point.elapsed_seconds
            if second > self.forecast_at:
                raise PydanticCustomError("FUTURE_MEASUREMENT", "Measurement after forecast origin")
            if second < first_second:
                raise PydanticCustomError("OUTSIDE_HISTORY", "Measurement before historical window")
            if second <= previous:
                raise PydanticCustomError(
                    "TIMESTAMPS_NOT_INCREASING", "Measurement times must be strictly increasing"
                )
            previous = second
        return self

    def causal_history(self) -> tuple[History | None, str | None]:
        end = self.forecast_at
        start = end - HISTORY_SAMPLES + 1
        observed = {point.elapsed_seconds: point.bpm for point in self.measurements}
        if observed.get(start) is None or observed.get(end) is None:
            return None, "HISTORY_BOUNDARY_MISSING"

        history = []
        filled = gap = 0
        for second in range(start, end + 1):
            bpm = observed.get(second)
            if bpm is None:
                gap += 1
                if gap > MAX_GAP_SECONDS:
                    return None, "HISTORY_GAP_TOO_LONG"
                bpm = history[-1]
                filled += 1
            else:
                gap = 0
            history.append(bpm)

        return History(tuple(history), filled), None


class PredictionResult(BaseModel):
    model: Literal["ARIMA", "XGBoost"]
    version: str
    forecast_at: Second
    horizon_seconds: Horizon
    status: Literal["OK", "INSUFFICIENT_DATA", "MODEL_UNAVAILABLE", "CALCULATION_ERROR"]
    reason: str | None = None
    bpm: Bpm | None = None
    trend: Trend | None = None
    imputed_samples: int | None = None
    experimental: Literal[True] = True


class ValidationIssue(BaseModel):
    location: list[str | int]
    code: str


class InvalidRequest(BaseModel):
    status: Literal["INVALID_REQUEST"] = "INVALID_REQUEST"
    reason: str
    errors: list[ValidationIssue]
    experimental: Literal[True] = True
