"""Deterministic partitions and causal BPM windows on a one-second grid."""

from dataclasses import dataclass
from random import Random

from .bidmc import Record


@dataclass(frozen=True)
class History:
    bpm: tuple[float, ...]
    filled: int


@dataclass(frozen=True)
class Window:
    record_id: str
    origin_second: int
    target_second: int
    history: History
    actual_bpm: float


def split_records(record_ids, seed: int) -> dict[str, tuple[str, ...]]:
    ids = sorted(record_ids)
    if len(ids) < 7 or len(ids) != len(set(ids)):
        raise ValueError("A split requires at least seven distinct recording IDs")
    Random(seed).shuffle(ids)
    n_train = round(0.70 * len(ids))
    n_validation = round(0.15 * len(ids))
    return {
        "train": tuple(sorted(ids[:n_train])),
        "validation": tuple(sorted(ids[n_train:n_train + n_validation])),
        "test": tuple(sorted(ids[n_train + n_validation:])),
    }


def read_history(record: Record, origin: int, length: int, max_gap: int) -> History | None:
    first = origin - length + 1
    if first not in record.observed or origin not in record.observed:
        return None

    bpm = []
    filled = gap = 0
    for second in range(first, origin + 1):
        observed = record.observed.get(second)
        if observed is None:
            gap += 1
            if gap > max_gap:
                return None
            bpm.append(bpm[-1])
            filled += 1
        else:
            gap = 0
            bpm.append(observed)
    return History(tuple(bpm), filled)


def collect_windows(
    records: list[Record],
    lengths: tuple[int, ...],
    *,
    first_offset: int,
    horizon: int,
    stride: int,
    max_gap: int,
) -> tuple[dict[int, list[Window]], dict[str, int]]:
    windows = {length: [] for length in lengths}
    counts = {"origins": 0, "missing_target": 0, "unusable_history": 0, "eligible": 0}
    for record in records:
        for origin in range(record.first_second + first_offset, record.last_second - horizon + 1, stride):
            counts["origins"] += 1
            target = origin + horizon
            if target not in record.observed:
                counts["missing_target"] += 1
                continue
            histories = {length: read_history(record, origin, length, max_gap) for length in lengths}
            if any(history is None for history in histories.values()):
                counts["unusable_history"] += 1
                continue
            for length, history in histories.items():
                windows[length].append(Window(record.record_id, origin, target, history, record.observed[target]))
            counts["eligible"] += 1
    return windows, counts


def longest_observed_run(record: Record) -> tuple[float, ...]:
    longest = run = ()
    previous = None
    for second, bpm in record.observed.items():
        run = (*run, bpm) if previous == second - 1 else (bpm,)
        if len(run) > len(longest):
            longest = run
        previous = second
    return longest
