"""Train and evaluate a three-class HR trend model on the locked BIDMC split."""

import argparse
import csv
import json
import platform
from collections import Counter
from dataclasses import asdict, dataclass
from importlib.metadata import version
from itertools import product
from pathlib import Path

import numpy as np
from sklearn.metrics import accuracy_score, confusion_matrix, precision_recall_fscore_support
from xgboost import XGBClassifier

from .bidmc import DATASET_PATH, DATASET_URL, digest, load_records
from .trends import (
    CLASSES, FEATURE_NAMES, HISTORY_SAMPLES, MAX_GAP_SECONDS, STRIDE_SECONDS,
    TrendDefinition, TrendExample, prepare_examples,
)

PARTITIONS = ("train", "validation", "test")
ARIMA_REFERENCE = Path(__file__).with_name("results") / "arima-bidmc-1.0.0.json"
FIXED_PARAMETERS = {
    "objective": "multi:softprob",
    "num_class": len(CLASSES),
    "eval_metric": "mlogloss",
    "tree_method": "hist",
    "device": "cpu",
    "learning_rate": 0.05,
    "min_child_weight": 5,
    "reg_lambda": 1.0,
    "subsample": 1.0,
    "colsample_bytree": 1.0,
    "random_state": 42,
    "n_jobs": 1,
}


@dataclass(frozen=True)
class Candidate:
    max_depth: int
    n_estimators: int
    balanced: bool

    def parameters(self) -> dict:
        return {**FIXED_PARAMETERS, "max_depth": self.max_depth, "n_estimators": self.n_estimators}


CANDIDATES = tuple(Candidate(*values) for values in product((2, 4), (80, 160), (False, True)))


def reference_split(reference: dict, record_ids, manifest_sha: str) -> dict[str, list[str]]:
    if reference["source"]["manifest_sha256"] != manifest_sha:
        raise ValueError("The dataset manifest differs from the ARIMA reference")
    parts = reference["record_split"]
    if set(parts) != set(PARTITIONS) or any(not parts[name] for name in PARTITIONS):
        raise ValueError("The ARIMA reference must provide three nonempty partitions")
    ids = [record_id for name in PARTITIONS for record_id in parts[name]]
    if len(ids) != len(set(ids)) or set(ids) != set(record_ids):
        raise ValueError("The reference split must cover all records with no overlap")
    return {name: parts[name] for name in PARTITIONS}


def arrays(examples: list[TrendExample]) -> tuple[np.ndarray, np.ndarray]:
    if not examples:
        raise ValueError("No eligible examples in a partition for this horizon")
    return np.asarray([example.features for example in examples], dtype=np.float32), np.asarray(
        [example.label for example in examples], dtype=np.int32,
    )


def distribution(labels: np.ndarray) -> dict[str, int]:
    return dict(zip(CLASSES, np.bincount(labels, minlength=len(CLASSES)).tolist(), strict=True))


def majority_class(training_labels: np.ndarray) -> int:
    return int(np.bincount(training_labels, minlength=len(CLASSES)).argmax())


def training_weights(labels: np.ndarray) -> np.ndarray:
    frequencies = np.bincount(labels, minlength=len(CLASSES))
    if (frequencies == 0).any():
        raise ValueError("All three classes must occur in training for this threshold and horizon")
    return len(labels) / (len(CLASSES) * frequencies[labels])


def classification_metrics(actual: np.ndarray, predicted: np.ndarray) -> dict:
    codes = list(range(len(CLASSES)))
    precision, recall, f1, support = precision_recall_fscore_support(
        actual, predicted, labels=codes, zero_division=0,
    )
    return {
        "accuracy": float(accuracy_score(actual, predicted)),
        "f1_macro": float(f1.mean()),
        "by_class": {
            name: {
                "precision": float(precision[i]), "recall": float(recall[i]),
                "f1": float(f1[i]), "support": int(support[i]),
            }
            for i, name in enumerate(CLASSES)
        },
        "predicted_distribution": distribution(predicted),
        "confusion_matrix": confusion_matrix(actual, predicted, labels=codes).tolist(),
    }


def choose_classifier(train: tuple, validation: tuple) -> tuple[Candidate, XGBClassifier, list[dict]]:
    train_x, train_y = train
    validation_x, validation_y = validation
    weights = training_weights(train_y)
    scores = []
    best = None
    for candidate in CANDIDATES:
        model = XGBClassifier(**candidate.parameters())
        model.fit(train_x, train_y, sample_weight=weights if candidate.balanced else None)
        metrics = classification_metrics(validation_y, model.predict(validation_x))
        scores.append({
            **asdict(candidate),
            "accuracy": metrics["accuracy"],
            "f1_macro": metrics["f1_macro"],
        })
        rank = (metrics["f1_macro"], metrics["accuracy"], -candidate.max_depth, -candidate.n_estimators,
                not candidate.balanced)
        if best is None or rank > best[0]:
            best = (rank, candidate, model)
    _, candidate, model = best
    return candidate, model, scores


def describe_partition(ids: list[str], examples: list[TrendExample], counts: dict, labels: np.ndarray) -> dict:
    by_record = Counter(example.record_id for example in examples)
    return {
        "records": ids,
        "records_used": len(by_record),
        "examples_by_record": {record_id: by_record[record_id] for record_id in ids},
        "windows": counts,
        "imputed_windows": sum(example.filled_history_samples > 0 for example in examples),
        "imputed_history_samples": sum(example.filled_history_samples for example in examples),
        "actual_distribution": distribution(labels),
    }


def write_json(path: Path, data: dict) -> None:
    path.write_text(
        json.dumps(data, ensure_ascii=False, sort_keys=True, indent=2, allow_nan=False) + "\n",
        encoding="utf-8", newline="\n",
    )


def evaluate(data: Path, output: Path, definition: TrendDefinition) -> dict:
    manifest_sha, records = load_records(data)
    reference_bytes = ARIMA_REFERENCE.read_bytes()
    reference = json.loads(reference_bytes)
    ids = reference_split(reference, records, manifest_sha)
    details = {}

    def prepare(name: str) -> tuple[list[TrendExample], tuple[np.ndarray, np.ndarray]]:
        examples, counts = prepare_examples([records[record_id] for record_id in ids[name]], definition)
        features, labels = arrays(examples)
        details[name] = describe_partition(ids[name], examples, counts, labels)
        return examples, (features, labels)

    _, train = prepare("train")
    _, validation = prepare("validation")
    majority = majority_class(train[1])
    candidate, model, scores = choose_classifier(train, validation)

    # Opening the test windows occurs only after the choice of model and baseline.
    test_rows, (test_x, test_y) = prepare("test")
    probabilities = model.predict_proba(test_x)
    predictions = probabilities.argmax(axis=1)
    baseline = np.full(test_y.shape, majority)

    output.mkdir(parents=True, exist_ok=True)
    model_path = output / "model.ubj"
    model.save_model(model_path)
    restored = XGBClassifier(n_jobs=1)
    restored.load_model(model_path)
    if not np.array_equal(probabilities, restored.predict_proba(test_x)):
        raise RuntimeError("The reloaded XGBoost model changed test probabilities")

    model_parameters = {
        "classifier": "XGBClassifier",
        "parameters": candidate.parameters(),
        "training_weights": "inverse_train_frequency" if candidate.balanced else "none",
        "class_codes": dict(zip(CLASSES, range(len(CLASSES)), strict=True)),
        "feature_order": FEATURE_NAMES,
        "definition": asdict(definition),
        "history_samples": HISTORY_SAMPLES,
        "model_sha256": digest(model_path.read_bytes()),
    }
    identity = {
        "protocol": {
            "version": "bidmc-xgboost-v1",
            "cadence_seconds": 1,
            "stride_seconds": STRIDE_SECONDS,
            "max_forward_fill_seconds": MAX_GAP_SECONDS,
            "split_seed": reference["protocol"]["split_seed"],
        },
        "source": {
            "release": "BIDMC 1.0.0",
            "dataset_url": DATASET_URL,
            "manifest_sha256": manifest_sha,
            "arima_reference_sha256": digest(reference_bytes),
        },
        "environment": {
            "python": platform.python_version(),
            "platform": f"{platform.system()} {platform.machine()}",
            "packages": {name: version(name) for name in ("joblib", "numpy", "scipy", "scikit-learn", "threadpoolctl", "xgboost")},
        },
        "code": {
            name: digest(Path(__file__).with_name(name).read_bytes())
            for name in ("bidmc.py", "series.py", "trends.py", "evaluate_xgboost.py")
        },
        "model": model_parameters,
        "validation_candidates": scores,
    }
    result = {
        "run_id": digest(json.dumps(identity, sort_keys=True).encode("utf-8")),
        **identity,
        "partitions": details,
        "confusion_matrix_order": CLASSES,
        "test": {
            "xgboost": classification_metrics(test_y, predictions),
            "majority_class": CLASSES[majority],
            "majority_baseline": classification_metrics(test_y, baseline),
        },
    }
    with (output / "predictions.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow((
            "record_id", "origin_second", "target_second", "origin_bpm", "target_bpm", "actual_class",
            "predicted_class", "majority_class", *(f"p_{name}" for name in CLASSES),
        ))
        for example, predicted, proba in zip(test_rows, predictions, probabilities, strict=True):
            writer.writerow((
                example.record_id, example.origin_second, example.target_second, example.origin_bpm,
                example.target_bpm, CLASSES[example.label], CLASSES[predicted], CLASSES[majority],
                *(float(value) for value in proba),
            ))
    write_json(output / "model-parameters.json", model_parameters)
    write_json(output / "summary.json", result)
    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=DATASET_PATH)
    parser.add_argument("--output", type=Path, default=Path("tmp/c4-xgboost/reference"))
    parser.add_argument("--horizon", type=int, default=10, help="Forecast horizon in seconds")
    parser.add_argument("--fall-threshold", type=float, default=2.0, help="Positive BPM magnitude")
    parser.add_argument("--rise-threshold", type=float, default=2.0, help="Positive BPM magnitude")
    args = parser.parse_args()
    try:
        definition = TrendDefinition(args.horizon, args.fall_threshold, args.rise_threshold)
    except ValueError as error:
        parser.error(str(error))
    result = evaluate(args.data, args.output, definition)
    print(json.dumps({key: result[key] for key in ("run_id", "model", "test")}, indent=2))


if __name__ == "__main__":
    main()
