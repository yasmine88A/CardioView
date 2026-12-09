"""Run the reproducible BIDMC ARIMA versus persistence experiment."""

import argparse
import csv
import json
import math
import platform
from collections import Counter
from dataclasses import asdict, dataclass
from importlib.metadata import version
from pathlib import Path

from .arima import MAX_ITERATIONS, MINIMUM_HISTORY, Order, forecast_bpm, stationarity_p_value
from .bidmc import DATASET_PATH, DATASET_URL, Record, digest, load_records
from .series import Window, collect_windows, longest_observed_run, split_records

SEED = 42
HORIZON = 10
STRIDE = 20
MAX_GAP = 2
HISTORIES = (30, 60)
ORDERS = ((1, 0, 0), (2, 0, 0), (1, 1, 0), (0, 1, 1), (1, 1, 1))
PROTOCOL_VERSION = "bidmc-arima-v1"


@dataclass(frozen=True)
class Prediction:
    record_id: str
    origin_second: int
    target_second: int
    history_filled: int
    actual_bpm: float
    persistence_bpm: float
    arima_status: str
    arima_bpm: float | None


def predict_windows(windows: list[Window], order: Order, horizon: int) -> list[Prediction]:
    predictions = []
    for window in windows:
        result = forecast_bpm(window.history.bpm, order, horizon)
        predictions.append(Prediction(
            window.record_id, window.origin_second, window.target_second, window.history.filled,
            window.actual_bpm, window.history.bpm[-1], result.status, result.bpm,
        ))
    return predictions


def error_metrics(actual, predictions) -> dict:
    errors = [estimate - observed for observed, estimate in zip(actual, predictions, strict=True)]
    if not errors:
        return {"n": 0, "mae_bpm": None, "rmse_bpm": None}
    n = len(errors)
    return {
        "n": n,
        "mae_bpm": math.fsum(abs(error) for error in errors) / n,
        "rmse_bpm": math.sqrt(math.fsum(error ** 2 for error in errors) / n),
    }


def score(rows: list[Prediction]) -> dict:
    paired = [row for row in rows if row.arima_bpm is not None]
    actual = [row.actual_bpm for row in rows]
    paired_actual = [row.actual_bpm for row in paired]
    return {
        "arima": error_metrics(paired_actual, (row.arima_bpm for row in paired)),
        "persistence_same_windows": error_metrics(paired_actual, (row.persistence_bpm for row in paired)),
        "persistence_all": error_metrics(actual, (row.persistence_bpm for row in rows)),
        "arima_with_persistence_fallback": error_metrics(actual, (
            row.arima_bpm if row.arima_bpm is not None else row.persistence_bpm for row in rows
        )),
        "arima_statuses": dict(sorted(Counter(row.arima_status for row in rows).items())),
        "origins_with_imputation": sum(row.history_filled > 0 for row in rows),
        "imputed_history_slots": sum(row.history_filled for row in rows),
    }


def choose_on_validation(windows: dict[int, list[Window]]) -> tuple[dict, list[dict]]:
    candidates = []
    for length, eligible in windows.items():
        for order in ORDERS:
            metrics = score(predict_windows(eligible, order, HORIZON))
            candidates.append({"history": length, "order": order, **metrics})
    usable = [candidate for candidate in candidates if candidate["arima"]["n"] > 0]
    if not usable:
        raise ValueError("No successful ARIMA fit on the validation partition")
    selected = min(usable, key=lambda candidate: (
        candidate["arima_with_persistence_fallback"]["mae_bpm"],
        -candidate["arima"]["n"],
        sum(candidate["order"]),
        candidate["history"],
        candidate["order"],
    ))
    return selected, candidates


def window_series(records: list[Record], lengths: tuple[int, ...]) -> tuple[dict[int, list[Window]], dict[str, int]]:
    return collect_windows(
        records, lengths, first_offset=max(HISTORIES) - 1,
        horizon=HORIZON, stride=STRIDE, max_gap=MAX_GAP,
    )


def write_plot(path: Path, records: dict[str, Record], predictions: list[Prediction]) -> str:
    from matplotlib.figure import Figure

    record_id = sorted(row.record_id for row in predictions if row.arima_bpm is not None)[0]
    rows = [row for row in predictions if row.record_id == record_id]
    record = records[record_id]
    figure = Figure(figsize=(9, 4.5), layout="constrained")
    chart = figure.subplots()
    seconds = range(record.first_second, record.last_second + 1)
    chart.plot(
        seconds, [record.observed.get(second, math.nan) for second in seconds],
        color="#474159", linewidth=1.0, label="HR observée (1 Hz)",
    )
    chart.plot(
        [row.target_second for row in rows], [row.arima_bpm for row in rows],
        linestyle="none", marker="o", color="#8b2547", label="ARIMA",
    )
    chart.plot(
        [row.target_second for row in rows], [row.persistence_bpm for row in rows],
        linestyle="none", marker="x", color="#087875", label="Persistance",
    )
    chart.set(
        title=f"{record_id} · Test BIDMC · Prévisions à +{HORIZON} s",
        xlabel="Temps écoulé de la cible (s)", ylabel="Fréquence cardiaque (BPM)",
    )
    chart.grid(alpha=0.2)
    chart.legend()
    figure.savefig(path, dpi=160)
    return record_id


def evaluate(data: Path, output: Path) -> dict:
    manifest_sha, records = load_records(data)
    partitions = split_records(records, SEED)
    training_diagnostics = []
    for record_id in partitions["train"]:
        run = longest_observed_run(records[record_id])
        training_diagnostics.append({
            "id": record_id, "observed_run_length": len(run), "adf_p_value": stationarity_p_value(run),
        })

    validation, validation_counts = window_series(
        [records[record_id] for record_id in partitions["validation"]], HISTORIES,
    )
    selected, candidates = choose_on_validation(validation)
    length = selected["history"]
    test, test_counts = window_series([records[record_id] for record_id in partitions["test"]], (length,))
    predictions = predict_windows(test[length], selected["order"], HORIZON)
    if not any(row.arima_bpm is not None for row in predictions):
        raise ValueError("No successful ARIMA fit on the test partition")

    protocol = {
        "version": PROTOCOL_VERSION,
        "split_seed": SEED,
        "cadence_seconds": 1,
        "horizon_seconds": HORIZON,
        "origin_first_offset_seconds": max(HISTORIES) - 1,
        "stride_seconds": STRIDE,
        "max_forward_fill_seconds": MAX_GAP,
        "histories": HISTORIES,
        "orders": ORDERS,
        "max_arima_iterations": MAX_ITERATIONS,
        "minimum_history_samples": MINIMUM_HISTORY,
    }
    source = {
        "release": "BIDMC 1.0.0",
        "base_url": DATASET_URL,
        "manifest_sha256": manifest_sha,
        "records": [record.audit() for record in records.values()],
    }
    environment = {
        "python": platform.python_version(),
        "platform": f"{platform.system()} {platform.machine()}",
        "packages": {name: version(name) for name in (
            "matplotlib", "numpy", "pandas", "patsy", "scipy", "statsmodels",
        )},
    }
    module_hashes = {
        name: digest(Path(__file__).with_name(name).read_bytes())
        for name in ("arima.py", "bidmc.py", "evaluate_arima.py", "series.py")
    }
    identity = {"protocol": protocol, "source": source, "environment": environment, "code": module_hashes}
    result = {
        "run_id": digest(json.dumps(identity, sort_keys=True).encode("utf-8")),
        **identity,
        "record_split": partitions,
        "training_adf": training_diagnostics,
        "validation_windows": validation_counts,
        "validation_candidates": candidates,
        "selected": {"history": length, "order": selected["order"]},
        "test_windows": test_counts,
        "test": score(predictions),
        "test_by_record": {
            record_id: score([row for row in predictions if row.record_id == record_id])
            for record_id in partitions["test"]
        },
    }
    output.mkdir(parents=True, exist_ok=True)
    result["plot_record"] = write_plot(output / "predictions.png", records, predictions)
    with (output / "predictions.csv").open("w", encoding="utf-8", newline="") as csv_file:
        writer = csv.DictWriter(csv_file, fieldnames=list(Prediction.__dataclass_fields__), lineterminator="\n")
        writer.writeheader()
        writer.writerows(asdict(row) for row in predictions)
    (output / "summary.json").write_text(
        json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2, allow_nan=False) + "\n",
        encoding="utf-8", newline="\n",
    )
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=DATASET_PATH)
    parser.add_argument("--output", type=Path, default=Path("tmp/c4-arima/reference"))
    args = parser.parse_args()
    result = evaluate(args.data, args.output)
    print(json.dumps({key: result[key] for key in ("run_id", "selected", "test_windows", "test")}, indent=2))


if __name__ == "__main__":
    main()
