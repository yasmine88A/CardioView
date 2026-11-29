"""Compare l'export SQL de BIDMC 01 à son CSV original et à la provenance en base."""
import argparse
import csv
from decimal import Decimal
import hashlib
import json
import sys
from pathlib import Path

REFERENCE_SHA256 = "27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5"


def verify(source_path, stored_path, metadata_path):
    source_bytes = source_path.read_bytes()
    source_hash = hashlib.sha256(source_bytes).hexdigest()
    with source_path.open(encoding="utf-8-sig", newline="") as stream:
        source = list(csv.DictReader(stream, skipinitialspace=True))
    with stored_path.open(encoding="utf-8-sig", newline="") as stream:
        stored = list(csv.DictReader(stream))
    metadata = json.loads(metadata_path.read_text(encoding="utf-8-sig"))
    sizes_match = len(source) == len(stored)
    checks = {
        "source_matches_c305_sha256": source_hash == REFERENCE_SHA256,
        "archive_bytes_match_source": metadata["archiveSha256"] == source_hash,
        "declared_sha256_matches_source": metadata["sha256"] == source_hash,
        "all_source_rows_present": sizes_match,
        "all_original_hr_match": sizes_match and all(Decimal(s["HR"]) == Decimal(d["bpm"]) for s, d in zip(source, stored)),
        "all_original_times_match": sizes_match and all(Decimal(s["Time [s]"]) == Decimal(d["elapsed_seconds"]) for s, d in zip(source, stored)),
        "all_source_indices_match": sizes_match and all(int(row["index_mesure"]) == index for index, row in enumerate(stored)),
        "all_csv_lines_match": sizes_match and all(int(row["csv_line_number"]) == index + 2 for index, row in enumerate(stored)),
        "all_rows_belong_to_session": bool(stored) and all(int(row["seance_id"]) == metadata["seanceId"] for row in stored),
        "no_duplicate_indices": len({int(row["index_mesure"]) for row in stored}) == len(stored),
        "no_duplicate_times": len({Decimal(row["elapsed_seconds"]) for row in stored}) == len(stored),
        "technical_quality_recorded": bool(stored) and all(row["qualite"] == "VALIDATED" for row in stored),
        "imported_source_recorded": metadata["source"] == "IMPORTED",
        "database_counts_match": metadata["rowsRead"] == len(source) and metadata["rowsRejected"] == 0 and metadata["measurementCount"] == len(stored),
        "source_reference_recorded": metadata["referenceSource"] == "https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv",
        "local_identity_inactive": metadata["creatorActive"] is False,
    }
    return {"task": "C3-07", "source": source_path.name, "sourceSha256": source_hash,
            "seanceId": metadata["seanceId"], "expectedRows": len(source), "storedRows": len(stored),
            "checks": checks, "allChecksPassed": all(checks.values()),
            "firstStoredRow": stored[0] if stored else None, "lastStoredRow": stored[-1] if stored else None}


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("stored", type=Path)
    parser.add_argument("metadata", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    inputs = {args.source.resolve(), args.stored.resolve(), args.metadata.resolve()}
    if args.output.resolve() in inputs:
        parser.error("Le rapport ne doit pas écraser une source.")
    report = verify(args.source, args.stored, args.metadata)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Comparaison SQL/source : {report['storedRows']} mesures, {sum(report['checks'].values())}/{len(report['checks'])} contrôles réussis.")
    return 0 if report["allChecksPassed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
