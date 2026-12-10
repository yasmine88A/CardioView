"""Features known at the forecast origin and separate experimental HR labels."""

from dataclasses import dataclass
from math import isfinite
from statistics import linear_regression, mean, pstdev

from .bidmc import Record
from .series import collect_windows

CLASSES = ("BAISSE", "STABLE", "HAUSSE")
HISTORY_SAMPLES = 60
LAGS = (0, 1, 2, 5, 10, 20, 40)
STRIDE_SECONDS = 5
MAX_GAP_SECONDS = 2
FEATURE_NAMES = tuple(f"hr_lag_{lag}s" for lag in LAGS) + (
    "mean_60", "std_60", "variation_60", "variation_5s", "slope_60_bpm_per_s",
)


@dataclass(frozen=True)
class TrendDefinition:
    horizon_seconds: int = 10
    fall_threshold_bpm: float = 2.0
    rise_threshold_bpm: float = 2.0

    def __post_init__(self) -> None:
        if type(self.horizon_seconds) is not int or self.horizon_seconds < 1:
            raise ValueError("The horizon must be a positive integer in seconds")
        if not all(isfinite(value) and value > 0 for value in (
            self.fall_threshold_bpm, self.rise_threshold_bpm,
        )):
            raise ValueError("Both experimental thresholds must be positive and finite")


@dataclass(frozen=True)
class TrendExample:
    record_id: str
    origin_second: int
    target_second: int
    origin_bpm: float
    target_bpm: float
    label: int
    features: tuple[float, ...]
    filled_history_samples: int


def causal_features(history: tuple[float, ...]) -> tuple[float, ...]:
    if len(history) != HISTORY_SAMPLES or any(not isfinite(bpm) or bpm <= 0 for bpm in history):
        raise ValueError("Expected 60 finite positive HR samples through the forecast origin")
    lags = tuple(history[-1 - lag] for lag in LAGS)
    return lags + (
        mean(history),
        pstdev(history),
        history[-1] - history[0],
        history[-1] - history[-6],
        linear_regression(range(HISTORY_SAMPLES), history).slope,
    )


def encode_trend(delta_bpm: float, definition: TrendDefinition) -> int:
    if not isfinite(delta_bpm):
        raise ValueError("The future HR change must be finite")
    if delta_bpm <= -definition.fall_threshold_bpm:
        return 0
    if delta_bpm >= definition.rise_threshold_bpm:
        return 2
    return 1


def prepare_examples(records: list[Record], definition: TrendDefinition) -> tuple[list[TrendExample], dict]:
    windows, counts = collect_windows(
        records, (HISTORY_SAMPLES,), first_offset=HISTORY_SAMPLES - 1,
        horizon=definition.horizon_seconds, stride=STRIDE_SECONDS, max_gap=MAX_GAP_SECONDS,
    )
    examples = []
    for window in windows[HISTORY_SAMPLES]:
        history = window.history.bpm
        origin_bpm = history[-1]
        features = causal_features(history)
        label = encode_trend(window.actual_bpm - origin_bpm, definition)
        examples.append(TrendExample(
            window.record_id, window.origin_second, window.target_second, origin_bpm, window.actual_bpm,
            label, features, window.history.filled,
        ))
    return examples, counts
