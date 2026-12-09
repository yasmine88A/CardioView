"""Forecast a future HR in BPM using only the supplied historical window."""

import math
import warnings
from collections.abc import Sequence
from dataclasses import dataclass

from numpy.linalg import LinAlgError
from statsmodels.tools.sm_exceptions import ConvergenceWarning
from statsmodels.tsa.arima.model import ARIMA
from statsmodels.tsa.stattools import adfuller

Order = tuple[int, int, int]
MINIMUM_HISTORY = 20
MAX_ITERATIONS = 100


@dataclass(frozen=True)
class Forecast:
    status: str
    bpm: float | None = None


def forecast_bpm(history: Sequence[float], order: Order, horizon: int) -> Forecast:
    if type(horizon) is not int or horizon <= 0:
        raise ValueError("Horizon must be a positive integer (seconds at 1 Hz)")
    if len(order) != 3 or any(type(value) is not int or value < 0 for value in order):
        raise ValueError("ARIMA order must contain three nonnegative integers")
    if len(history) < max(MINIMUM_HISTORY, 2 * sum(order) + 1):
        return Forecast("insufficient_history")
    if any(not math.isfinite(bpm) or bpm <= 0 for bpm in history):
        return Forecast("invalid_history")
    if max(history) == min(history):
        return Forecast("constant_history")

    try:
        with warnings.catch_warnings(record=True) as notes:
            warnings.simplefilter("always")
            fitted = ARIMA(
                list(history), order=order, trend="c" if order[1] == 0 else "n",
                enforce_stationarity=True, enforce_invertibility=True,
            ).fit(method_kwargs={"maxiter": MAX_ITERATIONS})
            if not fitted.mle_retvals.get("converged") or any(
                issubclass(note.category, ConvergenceWarning) for note in notes
            ):
                return Forecast("non_converged")
            bpm = float(fitted.forecast(steps=horizon)[-1])
    except (ValueError, ArithmeticError, LinAlgError):
        return Forecast("fit_error")
    return Forecast("ok", bpm) if math.isfinite(bpm) and bpm > 0 else Forecast("invalid_prediction")


def stationarity_p_value(history: Sequence[float]) -> float | None:
    if len(history) < MINIMUM_HISTORY or min(history) == max(history):
        return None
    try:
        p_value = float(adfuller(history, regression="c", autolag="AIC")[1])
    except (ValueError, LinAlgError):
        return None
    return p_value if math.isfinite(p_value) else None
