"""Cas techniques construits pour éprouver l'audit, sans données patient réelles."""

from contextlib import redirect_stderr, redirect_stdout
from decimal import Decimal
import hashlib
from io import StringIO
import json
from pathlib import Path
import sys
import tempfile
import unittest

PROJECT_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(PROJECT_ROOT / "scripts"))
from audit_bidmc_csv import AuditError, audit_file, main, markdown_report


class CsvAuditTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.csv = self.root / "sample.csv"

    def write_csv(self, content):
        self.csv.write_text(content, encoding="utf-8")
        return self.csv

    def run_cli(self, arguments):
        output, errors = StringIO(), StringIO()
        with redirect_stdout(output), redirect_stderr(errors):
            result = main(arguments)
        return result, output.getvalue(), errors.getvalue()

    def test_uses_hr_instead_of_pulse_and_reads_entire_file(self):
        self.write_csv("Time [s], HR, PULSE\n0,94,7\n1,92,8\n2,93,9\n")
        original = self.csv.read_bytes()
        result = audit_file(self.csv, sample_size=1)
        self.assertEqual(result["rows"]["read"], 3)
        self.assertEqual(result["hr"]["minimum_bpm"], 92)
        self.assertEqual(result["hr"]["maximum_bpm"], 94)
        self.assertEqual(result["hr"]["mean_bpm"], 93)
        self.assertEqual(result["columns"]["selected_hr"], "HR")
        self.assertEqual(result["columns"]["ignored"], ["PULSE"])
        self.assertEqual(result["samples"]["first"][0]["cells"][0], "0")
        self.assertEqual(result["samples"]["last"][0]["cells"][0], "2")
        self.assertEqual(result["issues"], [])
        self.assertEqual(self.csv.read_bytes(), original)
        self.assertEqual(result["source"]["sha256"], hashlib.sha256(original).hexdigest())

    def test_preserves_original_header_and_handles_utf8_bom(self):
        self.write_csv("\ufeffTime [s], HR ,PULSE\r\n0,94,93\r\n")
        result = audit_file(self.csv)
        self.assertEqual(result["columns"]["original"], ["Time [s]", " HR ", "PULSE"])
        self.assertEqual(result["columns"]["normalized_names"], ["Time [s]", "HR", "PULSE"])

    def test_missing_hr_is_reported_without_imputation(self):
        self.write_csv("Time [s],HR\n0,94\n1,\n2,NaN\n3,N/A\n")
        result = audit_file(self.csv)
        self.assertEqual(result["hr"]["missing"], 3)
        self.assertEqual(result["hr"]["numeric"], 1)
        self.assertEqual(result["rows"]["numeric_time_and_hr"], 1)
        self.assertEqual(result["hr"]["mean_bpm"], 94)
        self.assertEqual([issue["line"] for issue in result["issues"]], [3, 4, 5])
        self.assertEqual(result["samples"]["first"][2]["cells"][1], "NaN")
        self.assertEqual(result["time"]["missing_grid_points"], 0)

    def test_non_numeric_and_infinite_values_are_separate(self):
        self.write_csv("Time [s],HR\n0,abc\nfoo,90\n2,Infinity\n3,NaN\n")
        result = audit_file(self.csv)
        self.assertEqual(result["time"]["non_numeric"], 1)
        self.assertEqual(result["hr"]["non_numeric"], 1)
        self.assertEqual(result["hr"]["non_finite"], 1)
        self.assertEqual(result["hr"]["missing"], 1)
        json.dumps(result, allow_nan=False)

    def test_non_adjacent_duplicate_and_backwards_time_are_detected(self):
        self.write_csv("Time [s],HR\n0,80\n1,81\n0,82\n2,83\n")
        result = audit_file(self.csv)
        self.assertEqual(result["time"]["duplicates"], 1)
        self.assertEqual(result["time"]["backwards_transitions"], 1)
        self.assertEqual(result["time"]["missing_grid_points"], 0)
        duplicate = next(issue for issue in result["issues"] if issue["code"] == "duplicate_time")
        self.assertEqual(duplicate["line"], 4)
        self.assertEqual(duplicate["first_line"], 2)

    def test_gap_counts_absent_time_points_on_one_second_grid(self):
        self.write_csv("Time [s],HR\n0,80\n1,81\n4,84\n")
        result = audit_file(self.csv)
        self.assertEqual(result["time"]["missing_grid_points"], 2)
        self.assertEqual(result["time"]["gaps"], [
            {"after_seconds": 1.0, "before_seconds": 4.0, "missing_grid_points": 2}
        ])
        self.assertEqual(result["time"]["unexpected_positive_steps"], 1)
        self.assertEqual(result["time"]["positive_steps"], {"1": 1, "3": 1})

    def test_off_grid_times_do_not_invent_missing_point_count(self):
        self.write_csv("Time [s],HR\n0,80\n1.5,81\n3,82\n")
        result = audit_file(self.csv)
        self.assertFalse(result["time"]["all_on_expected_grid"])
        self.assertIsNone(result["time"]["missing_grid_points"])
        self.assertTrue(all(gap["missing_grid_points"] is None for gap in result["time"]["gaps"]))

    def test_decimal_cadence_is_not_distorted_by_float_rounding(self):
        self.write_csv("Time [s],HR\n0,80\n0.1,81\n0.2,82\n0.4,84\n")
        result = audit_file(self.csv, interval=Decimal("0.1"))
        self.assertEqual(result["time"]["missing_grid_points"], 1)
        self.assertEqual(result["time"]["unexpected_positive_steps"], 1)

    def test_unreadable_records_break_adjacency_without_silent_row_loss(self):
        self.write_csv("Time [s],HR\n0,80\n,81\n2,82\n1,92,extra\n3,83\n")
        result = audit_file(self.csv)
        self.assertEqual(result["rows"]["read"], 5)
        self.assertEqual(result["rows"]["structural_errors"], 1)
        self.assertEqual(result["time"]["missing"], 1)
        self.assertEqual(result["time"]["backwards_transitions"], 0)
        self.assertEqual(result["time"]["unexpected_positive_steps"], 0)
        self.assertEqual(result["hr"]["numeric"], 4)

    def test_never_substitutes_pulse_or_pr_when_hr_is_absent(self):
        for alternative in ("PULSE", "PR", "HR_other"):
            with self.subTest(alternative=alternative):
                self.write_csv(f"Time [s],{alternative}\n0,90\n")
                with self.assertRaisesRegex(AuditError, "HR"):
                    audit_file(self.csv)

    def test_ambiguous_headers_and_empty_column_names_fail(self):
        for header in ("Time [s],HR, HR ", "Time [s],HR,"):
            with self.subTest(header=header):
                self.write_csv(header + "\n0,90,91\n")
                with self.assertRaises(AuditError):
                    audit_file(self.csv)

    def test_empty_and_malformed_inputs_fail_without_partial_success(self):
        for content in ("", "Time [s],HR\n", 'Time [s],HR\n0,"unfinished\n'):
            with self.subTest(content=content):
                self.write_csv(content)
                with self.assertRaises(AuditError):
                    audit_file(self.csv)

    def test_checksum_match_and_tampering(self):
        self.write_csv("Time [s],HR\n0,90\n")
        digest = hashlib.sha256(self.csv.read_bytes()).hexdigest()
        manifest = self.root / "SHA256SUMS.txt"
        manifest.write_text(f"{digest}  bidmc_csv/sample.csv\n", encoding="utf-8")
        result = audit_file(self.csv, checksum_file=manifest)
        self.assertTrue(result["source"]["checksum_verification"]["matches"])
        self.write_csv("Time [s],HR\n0,91\n")
        with self.assertRaisesRegex(AuditError, "SHA-256"):
            audit_file(self.csv, checksum_file=manifest)

    def test_duplicate_manifest_entry_is_not_trusted(self):
        self.write_csv("Time [s],HR\n0,90\n")
        digest = hashlib.sha256(self.csv.read_bytes()).hexdigest()
        manifest = self.root / "SHA256SUMS.txt"
        manifest.write_text(f"{digest}  bidmc_csv/sample.csv\n" * 2, encoding="utf-8")
        with self.assertRaisesRegex(AuditError, "ambigu"):
            audit_file(self.csv, checksum_file=manifest)

    def test_cli_writes_consistent_json_and_markdown(self):
        self.write_csv("Time [s],HR\n0,90\n1,92\n")
        json_path, markdown_path = self.root / "report.json", self.root / "report.md"
        code, _, errors = self.run_cli([str(self.csv), "--output", str(json_path), "--markdown", str(markdown_path)])
        self.assertEqual(code, 0, errors)
        result = json.loads(json_path.read_text(encoding="utf-8"))
        self.assertEqual(result["rows"]["read"], 2)
        self.assertEqual(markdown_path.read_text(encoding="utf-8"), markdown_report(result))

    def test_cli_preserves_source_and_manifest_when_output_collides(self):
        self.write_csv("Time [s],HR\n0,90\n")
        original = self.csv.read_bytes()
        for arguments in (["--output", str(self.csv)], ["--markdown", str(self.csv)]):
            code, _, _ = self.run_cli([str(self.csv), *arguments])
            self.assertEqual(code, 2)
            self.assertEqual(self.csv.read_bytes(), original)
        manifest = self.root / "SHA256SUMS.txt"
        manifest.write_text(f"{hashlib.sha256(original).hexdigest()}  bidmc_csv/sample.csv\n", encoding="utf-8")
        original_manifest = manifest.read_bytes()
        code, _, _ = self.run_cli([str(self.csv), "--checksum-file", str(manifest),
                                   "--output", str(manifest)])
        self.assertEqual(code, 2)
        self.assertEqual(manifest.read_bytes(), original_manifest)
        path = self.root / "same-output"
        code, _, _ = self.run_cli([str(self.csv), "--output", str(path), "--markdown", str(path)])
        self.assertEqual(code, 2)
        self.assertFalse(path.exists())

    def test_cli_bad_arguments_and_missing_file_return_error(self):
        self.write_csv("Time [s],HR\n0,90\n")
        for interval in ("NaN", "Infinity", "0", "-1", "abc"):
            with self.subTest(interval=interval):
                code, _, _ = self.run_cli([str(self.csv), "--interval-seconds", interval])
                self.assertEqual(code, 2)
        code, _, _ = self.run_cli([str(self.root / "missing.csv")])
        self.assertEqual(code, 2)
        code, _, _ = self.run_cli([str(self.csv), "--sample-size", "0"])
        self.assertEqual(code, 2)


if __name__ == "__main__":
    unittest.main()
