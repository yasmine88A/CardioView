from math import sqrt

import numpy as np
import pytest
from xgboost import XGBClassifier

from training.bidmc import parse_numerics
from training.evaluate_xgboost import (
    classification_metrics, choose_classifier, majority_class, reference_split, training_weights,
)
from training.trends import FEATURE_NAMES, TrendDefinition, causal_features, encode_trend, prepare_examples


def make_record(values):
    csv = "Time [s],HR\n" + "".join(f"{second},{bpm}\n" for second, bpm in enumerate(values))
    return parse_numerics("r1", csv.encode())


@pytest.mark.parametrize(("delta", "label"), [
    (-3, 0), (-2, 0), (-1.9, 1), (0, 1), (1.9, 1), (2, 2), (3, 2),
])
def test_default_labels_include_threshold_boundaries(delta, label):
    assert encode_trend(delta, TrendDefinition()) == label


def test_thresholds_can_be_asymmetric():
    definition = TrendDefinition(horizon_seconds=5, fall_threshold_bpm=1, rise_threshold_bpm=3)
    assert encode_trend(-1, definition) == 0
    assert encode_trend(2, definition) == 1
    assert encode_trend(3, definition) == 2


@pytest.mark.parametrize("values", [(0, 2, 2), (2.1, 2, 2), (10, 0, 2), (10, 2, float("inf"))])
def test_invalid_definition_is_rejected(values):
    with pytest.raises(ValueError):
        TrendDefinition(*values)


def test_features_are_past_lags_and_statistics_on_a_one_second_grid():
    history = tuple(range(60, 120))
    features = dict(zip(FEATURE_NAMES, causal_features(history), strict=True))
    assert features["hr_lag_0s"] == 119
    assert features["hr_lag_40s"] == 79
    assert features["mean_60"] == 89.5
    assert features["std_60"] == pytest.approx(sqrt((60 ** 2 - 1) / 12))
    assert features["variation_60"] == 59
    assert features["variation_5s"] == 5
    assert features["slope_60_bpm_per_s"] == 1


def test_changing_every_future_measure_changes_label_but_not_features():
    history = [80] * 60
    history[3:5] = ["", ""]
    fall, _ = prepare_examples([make_record([*history, *([75] * 10)])], TrendDefinition())
    rise, _ = prepare_examples([make_record([*history, *([85] * 10)])], TrendDefinition())
    assert len(fall) == len(rise) == 1
    assert (fall[0].origin_second, fall[0].target_second) == (59, 69)
    assert fall[0].features == rise[0].features == causal_features((80,) * 60)
    assert fall[0].filled_history_samples == rise[0].filled_history_samples == 2
    assert (fall[0].label, rise[0].label) == (0, 2)


def test_missing_future_observation_is_excluded_without_imputing_a_label():
    examples, counts = prepare_examples([make_record([80] * 69 + [""])], TrendDefinition())
    assert not examples
    assert counts == {"origins": 1, "missing_target": 1, "unusable_history": 0, "eligible": 0}


def test_reference_partitions_reject_overlap_and_changed_manifest():
    result = {
        "source": {"manifest_sha256": "reference"},
        "record_split": {"train": ["a", "b"], "validation": ["c"], "test": ["d"]},
    }
    assert reference_split(result, {"a", "b", "c", "d"}, "reference") == result["record_split"]
    with pytest.raises(ValueError, match="manifest"):
        reference_split(result, {"a", "b", "c", "d"}, "changed")
    result["record_split"]["test"].append("b")
    with pytest.raises(ValueError, match="no overlap"):
        reference_split(result, {"a", "b", "c", "d"}, "reference")


def test_baseline_is_majority_in_training_and_all_classes_enter_macro_metrics():
    training = np.asarray([1, 1, 1, 0, 2])
    held_out = np.asarray([0, 0, 1, 2])
    guess = majority_class(training)
    assert guess == 1
    results = classification_metrics(held_out, np.full(held_out.shape, guess))
    assert results["accuracy"] == 0.25
    assert results["by_class"]["STABLE"]["recall"] == 1
    assert results["by_class"]["BAISSE"]["precision"] == 0
    assert results["f1_macro"] == pytest.approx(0.4 / 3)
    assert results["confusion_matrix"] == [[0, 2, 0], [0, 1, 0], [0, 1, 0]]


def test_class_weights_use_training_frequency_and_reject_an_absent_class():
    labels = np.asarray([0, 1, 1, 1, 2])
    weights = training_weights(labels)
    assert weights[0] == weights[4] == pytest.approx(5 / 3)
    assert weights[1] == weights[2] == weights[3] == pytest.approx(5 / 9)
    with pytest.raises(ValueError, match="three classes"):
        training_weights(np.asarray([0, 1, 1]))


def test_real_training_selection_and_native_model_round_trip(tmp_path):
    labels = np.repeat(np.arange(3), 30)
    rows = np.column_stack((labels * 10, np.tile(np.arange(30), 3))).astype(np.float32)
    validation_labels = np.arange(3)
    validation = np.column_stack((validation_labels * 10, [5, 12, 19])).astype(np.float32)
    winner, model, scores = choose_classifier((rows, labels), (validation, validation_labels))
    assert len(scores) == 8
    assert max(score["f1_macro"] for score in scores) == 1
    assert winner.n_estimators == 80
    assert np.array_equal(model.predict(validation), validation_labels)
    path = tmp_path / "trend.ubj"
    model.save_model(path)
    restored = XGBClassifier(n_jobs=1)
    restored.load_model(path)
    assert np.array_equal(restored.predict_proba(validation), model.predict_proba(validation))
