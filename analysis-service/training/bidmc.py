"""Acquire, verify and audit the HR time series from BIDMC 1.0.0."""

import argparse
import csv
import hashlib
import io
import math
import re
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from decimal import Decimal, InvalidOperation
from pathlib import Path
from urllib.request import urlopen

DATASET_URL = "https://physionet.org/files/bidmc/1.0.0/"
DATASET_PATH = Path("data/physionet/bidmc/1.0.0")
RECORD_IDS = tuple(f"bidmc_{number:02}" for number in range(1, 54))
MISSING_HR = {"", "nan", "na", "n/a", "null"}


@dataclass(frozen=True)
class Record:
    record_id: str
    sha256: str
    first_second: int
    last_second: int
    observed: dict[int, float]
    rows: int
    missing_hr_rows: int
    invalid_hr_rows: int
    invalid_time_rows: int
    duplicate_time_rows: int
    decreasing_time_rows: int
    absent_seconds: int

    def audit(self) -> dict:
        return {
            "id": self.record_id,
            "sha256": self.sha256,
            "first_second": self.first_second,
            "last_second": self.last_second,
            "duration_seconds": self.last_second - self.first_second,
            "rows": self.rows,
            "usable_hr": len(self.observed),
            "missing_hr_rows": self.missing_hr_rows,
            "invalid_hr_rows": self.invalid_hr_rows,
            "invalid_time_rows": self.invalid_time_rows,
            "duplicate_time_rows": self.duplicate_time_rows,
            "decreasing_time_rows": self.decreasing_time_rows,
            "absent_seconds": self.absent_seconds,
        }


def numeral_path(record_id: str) -> str:
    return f"bidmc_csv/{record_id}_Numerics.csv"


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def read_checksums(manifest: bytes) -> dict[str, str]:
    expected = {numeral_path(record_id): record_id for record_id in RECORD_IDS}
    checksums = {}
    for line in manifest.decode("ascii").splitlines():
        checksum, path = line.split(maxsplit=1)
        record_id = expected.get(path.lstrip("*").removeprefix("./"))
        if record_id is None:
            continue
        if record_id in checksums or not re.fullmatch(r"[0-9a-fA-F]{64}", checksum):
            raise ValueError(f"Invalid or ambiguous BIDMC checksum for {record_id}")
        checksums[record_id] = checksum.lower()
    if checksums.keys() != set(RECORD_IDS):
        raise ValueError("BIDMC manifest must cover all 53 Numerics files")
    return checksums


def verified_bytes(path: Path, data: bytes, expected: str) -> bytes:
    if digest(data) != expected:
        raise ValueError(f"Official SHA-256 mismatch for {path}")
    return data


def download_bytes(relative_path: str) -> bytes:
    with urlopen(DATASET_URL + relative_path, timeout=60) as response:
        return response.read()


def save_new(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        with path.open("xb") as output:
            output.write(data)
    except FileExistsError:
        if path.read_bytes() != data:
            raise


def download_reference(root: Path) -> None:
    manifest_path = root / "SHA256SUMS.txt"
    manifest = manifest_path.read_bytes() if manifest_path.exists() else download_bytes("SHA256SUMS.txt")
    checksums = read_checksums(manifest)
    save_new(manifest_path, manifest)
    license_path = root / "LICENSE"
    if not license_path.exists():
        save_new(license_path, download_bytes("LICENSE"))

    def download_record(record_id: str) -> None:
        relative_path = numeral_path(record_id)
        path = root / relative_path
        if path.exists():
            verified_bytes(path, path.read_bytes(), checksums[record_id])
        else:
            save_new(path, verified_bytes(path, download_bytes(relative_path), checksums[record_id]))

    with ThreadPoolExecutor(max_workers=6) as pool:
        list(pool.map(download_record, RECORD_IDS))


def parse_second(value: str) -> int | None:
    try:
        second = Decimal(value.strip())
    except InvalidOperation:
        return None
    if not second.is_finite() or second < 0 or second != second.to_integral_value():
        return None
    return int(second)


def parse_numerics(record_id: str, data: bytes) -> Record:
    reader = csv.reader(io.StringIO(data.decode("utf-8-sig"), newline=""), strict=True)
    header = [column.strip() for column in next(reader, [])]
    if header.count("Time [s]") != 1 or header.count("HR") != 1:
        raise ValueError(f"{record_id}: expected one Time [s] and one HR column")
    time_column = header.index("Time [s]")
    hr_column = header.index("HR")
    seen = set()
    observed = {}
    previous = None
    rows = missing_hr = invalid_hr = invalid_time = duplicates = decreasing = 0

    for row in reader:
        rows += 1
        if len(row) != len(header):
            raise ValueError(f"{record_id}: column count mismatch on CSV line {reader.line_num}")

        hr_text = row[hr_column].strip()
        if hr_text.lower() in MISSING_HR:
            missing_hr += 1
            bpm = None
        else:
            try:
                bpm = float(hr_text)
            except ValueError:
                bpm = math.nan
            if not math.isfinite(bpm) or bpm <= 0:
                invalid_hr += 1
                bpm = None

        second = parse_second(row[time_column])
        if second is None:
            invalid_time += 1
            continue
        if previous is not None and second < previous:
            decreasing += 1
        previous = second
        if second in seen:
            duplicates += 1
            observed.pop(second, None)
            continue
        seen.add(second)
        if bpm is not None:
            observed[second] = bpm

    if not seen:
        raise ValueError(f"{record_id}: no timestamp on the 1 s grid")
    first, last = min(seen), max(seen)
    return Record(
        record_id, digest(data), first, last, dict(sorted(observed.items())),
        rows, missing_hr, invalid_hr, invalid_time, duplicates, decreasing,
        last - first + 1 - len(seen),
    )


def load_records(root: Path) -> tuple[str, dict[str, Record]]:
    manifest = (root / "SHA256SUMS.txt").read_bytes()
    checksums = read_checksums(manifest)
    records = {}
    for record_id in RECORD_IDS:
        path = root / numeral_path(record_id)
        data = verified_bytes(path, path.read_bytes(), checksums[record_id])
        records[record_id] = parse_numerics(record_id, data)
    return digest(manifest), records


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Download and verify the 53 BIDMC Numerics CSVs")
    parser.add_argument("--data", type=Path, default=DATASET_PATH)
    args = parser.parse_args()
    download_reference(args.data)
    print(f"{len(RECORD_IDS)} BIDMC Numerics CSVs verified")
