import math
from pathlib import Path
from random import Random

import pytest

from training import evaluate_arima
from training.arima import Forecast, forecast_bpm, stationarity_p_value
from training.bidmc import RECORD_IDS, numeral_path, parse_numerics, read_checksums, verified_bytes
from training.evaluate_arima import Prediction, choose_on_validation, error_metrics, score
from training.series import History, Window, collect_windows, longest_observed_run, read_history, split_records


def record(observed):
    csv_data = "Time [s],HR\n" + "".join(f"{second},{bpm}\n" for second, bpm in enumerate(observed))
    return parse_numerics("example", csv_data.encode())


def test_bpm_audit_preserves_time_and_ignores_pulse():
    data = (
        b"\xef\xbb\xbfTime [s], HR, PULSE\n2,81,200\n0,,200\n1,80,200\n"
        b"1,79,200\n3,not_numeric,200\n5,84,200\n5.5,85,200\n6,inf,200\n7,0,200\n"
    )
    parsed = parse_numerics("example", data)
    assert parsed.observed == {2: 81.0, 5: 84.0}
    assert parsed.first_second == 0 and parsed.last_second == 7
    assert parsed.audit() | {"sha256": None} == {
        "id": "example", "sha256": None, "first_second": 0, "last_second": 7,
        "duration_seconds": 7, "rows": 9, "usable_hr": 2, "missing_hr_rows": 1,
        "invalid_hr_rows": 3, "invalid_time_rows": 1, "duplicate_time_rows": 1,
        "decreasing_time_rows": 1, "absent_seconds": 1,
    }
    assert len(parsed.sha256) == 64


@pytest.mark.parametrize("data", [
    b"Time [s],PULSE\n0,75\n",
    b"Time [s],HR,HR\n0,75,75\n",
    b"Time [s],HR\n0,75,\n",
    b"Time [s],HR\n-1,75\n",
    b"Time [s],HR\nNaN,75\n",
])
def test_malformed_csv_is_rejected(data):
    with pytest.raises(ValueError):
        parse_numerics("example", data)


def test_manifest_requires_all_53_unique_matches():
    checksums = "\n".join(f"{'a' * 64} {numeral_path(record_id)}" for record_id in RECORD_IDS).encode()
    assert len(read_checksums(checksums)) == 53
    with pytest.raises(ValueError, match="53"):
        read_checksums(checksums.rsplit(b"\n", 1)[0])
    with pytest.raises(ValueError, match="ambiguous"):
        read_checksums(checksums + b"\n" + checksums.splitlines()[0])
    with pytest.raises(ValueError, match="SHA-256"):
        verified_bytes(Path("changed.csv"), b"tampered", "a" * 64)


def test_split_is_seeded_disjoint_and_independent_of_input_order():
    split = split_records(RECORD_IDS, 42)
    assert split == split_records(reversed(RECORD_IDS), 42)
    assert split != split_records(RECORD_IDS, 43)
    assert [len(ids) for ids in split.values()] == [37, 8, 8]
    assert sorted(record_id for ids in split.values() for record_id in ids) == list(RECORD_IDS)
    with pytest.raises(ValueError):
        split_records([*RECORD_IDS, RECORD_IDS[0]], 42)


def test_short_internal_gaps_use_only_the_last_observed_bpm():
    left = read_history(record([70, "", "", 74, 75, 99]), 4, 5, 2)
    right = read_history(record([70, "", "", 74, 75, 10]), 4, 5, 2)
    assert left == right == History((70, 70, 70, 74, 75), 2)


@pytest.mark.parametrize("values", [
    ["", 71, 72, 73, 74],
    [70, "", "", "", 74],
    [70, 71, 72, 73, ""],
])
def test_leading_trailing_and_long_gaps_exclude_history(values):
    assert read_history(record(values), 4, 5, 2) is None


def test_only_genuine_future_targets_and_chronological_origins_are_scored():
    windows, counts = collect_windows(
        [record([70, 71, 72, 73, "", 75, 76, 77, 78])],
        (3, 4), first_offset=2, horizon=2, stride=1, max_gap=2,
    )
    assert counts == {"eligible": 2, "missing_target": 1, "unusable_history": 2, "origins": 5}
    assert [window.origin_second for window in windows[3]] == [3, 5]
    assert [window.target_second for window in windows[3]] == [5, 7]
    assert [window.actual_bpm for window in windows[3]] == [75, 77]
    assert windows[3][1].history == History((73, 73, 75), 1)


def test_stationarity_diagnostic_uses_only_contiguous_observations():
    parsed = record([70, 71, "", 73, 74, 75])
    assert longest_observed_run(parsed) == (73, 74, 75)
    assert stationarity_p_value([70] * 30) is None
    assert stationarity_p_value((73, 74, 75)) is None
    rng = Random(11)
    p_value = stationarity_p_value([70 + rng.gauss(0, 2) for _ in range(90)])
    assert p_value is not None and 0 <= p_value <= 1


def test_arima_really_fits_a_seeded_series_and_is_repeatable():
    rng = Random(9)
    values = [72.0]
    for _ in range(59):
        values.append(72 + 0.65 * (values[-1] - 72) + rng.gauss(0, 1.5))
    output = forecast_bpm(values, (1, 0, 0), 10)
    assert output.status == "ok"
    assert output.bpm == pytest.approx(72, abs=4)
    assert forecast_bpm(values, (1, 0, 0), 10) == output


@pytest.mark.parametrize(("values", "status"), [
    ([70, 71], "insufficient_history"),
    ([70] * 30, "constant_history"),
    ([70] * 29 + [math.nan], "invalid_history"),
    ([70] * 29 + [-70], "invalid_history"),
])
def test_unusable_input_has_status_and_no_arima_value(values, status):
    assert forecast_bpm(values, (1, 1, 0), 10) == Forecast(status)


@pytest.mark.parametrize(("order", "horizon"), [
    ((1, 0, 0), 0), ((1, -1, 0), 10), ((1, 0, 0), 1.5),
])
def test_invalid_horizon_or_order_is_refused(order, horizon):
    with pytest.raises(ValueError):
        forecast_bpm([70] * 30, order, horizon)


def test_metrics_distinguish_paired_and_fallback_scores():
    rows = [
        Prediction("r", 29, 39, 1, 80, 70, "ok", 75),
        Prediction("r", 49, 59, 0, 85, 84, "non_converged", None),
    ]
    metrics = score(rows)
    assert metrics["arima"]["mae_bpm"] == 5
    assert metrics["persistence_same_windows"]["mae_bpm"] == 10
    assert metrics["persistence_all"]["mae_bpm"] == 5.5
    assert metrics["arima_with_persistence_fallback"]["mae_bpm"] == 3
    assert metrics["arima_with_persistence_fallback"]["rmse_bpm"] == pytest.approx(math.sqrt(13))
    assert metrics["arima_statuses"] == {"non_converged": 1, "ok": 1}
    assert metrics["imputed_history_slots"] == 1
    assert error_metrics([], []) == {"n": 0, "mae_bpm": None, "rmse_bpm": None}


def test_candidate_selection_calls_arima_with_history_only(monkeypatch):
    def fit(history, order, horizon):
        assert history == (75,) * 29 + (70,)
        assert horizon == 10
        return Forecast("ok", 81 if order == (2, 0, 0) else 76)

    monkeypatch.setattr(evaluate_arima, "forecast_bpm", fit)
    validation = Window("validation-record", 59, 69, History((75,) * 29 + (70,), 0), 80)
    selected, candidates = choose_on_validation({30: [validation]})
    assert len(candidates) == len(evaluate_arima.ORDERS)
    assert selected["order"] == (2, 0, 0)
    assert selected["history"] == 30
