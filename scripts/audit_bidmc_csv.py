"""C3-05 : examiner un CSV BIDMC sans le modifier ni l'importer en base.

Bibliothèque standard Python uniquement. Les règles d'acceptation d'un import
et son bilan métier appartiennent à C3-06 et ne sont pas définis ici.
"""

from __future__ import annotations

import argparse
from collections import Counter, deque
import csv
from decimal import Decimal, InvalidOperation
import hashlib
from io import StringIO
import json
import math
from pathlib import Path
import re
import sys


TIME_COLUMN = "Time [s]"
HR_COLUMN = "HR"
MISSING_TOKENS = {"", "nan", "na", "n/a", "null"}


class AuditError(ValueError):
    """Le fichier ne peut pas être examiné sans ambiguïté."""


def read_number(raw: str) -> tuple[Decimal | None, str | None]:
    text = raw.strip()
    if text.casefold() in MISSING_TOKENS:
        return None, "missing"
    try:
        value = Decimal(text)
    except InvalidOperation:
        return None, "non_numeric"
    if not value.is_finite() or not math.isfinite(float(value)):
        return None, "non_finite"
    return value, None


def verify_checksum(path: Path, manifest: Path, actual: str) -> dict:
    """Compare les octets à une entrée exacte du manifeste fourni, sans réseau."""
    expected_path = f"bidmc_csv/{path.name}"
    candidates = []
    for line in manifest.read_text(encoding="utf-8-sig").splitlines():
        parts = line.split(maxsplit=1)
        if len(parts) != 2:
            continue
        relative_path = parts[1].lstrip("*").removeprefix("./")
        if relative_path == expected_path and re.fullmatch(r"[0-9a-fA-F]{64}", parts[0]):
            candidates.append(parts[0].lower())
    if len(candidates) != 1:
        raise AuditError(f"Empreinte absente ou ambiguë pour {expected_path}.")
    if candidates[0] != actual:
        raise AuditError("Le SHA-256 du CSV ne correspond pas au manifeste fourni.")
    return {"manifest": manifest.name, "entry": expected_path, "matches": True}


def audit_file(
    path: Path,
    *,
    interval: Decimal = Decimal("1"),
    sample_size: int = 5,
    checksum_file: Path | None = None,
) -> dict:
    if not interval.is_finite() or interval <= 0 or not math.isfinite(float(interval)):
        raise AuditError("L'intervalle attendu doit être fini et strictement positif.")
    if sample_size < 1:
        raise AuditError("L'échantillon doit contenir au moins une ligne.")

    # Une seule lecture des octets : empreinte et analyse portent sur le même contenu.
    raw_bytes = path.read_bytes()
    digest = hashlib.sha256(raw_bytes).hexdigest()
    checksum = verify_checksum(path, checksum_file, digest) if checksum_file else None
    try:
        text = raw_bytes.decode("utf-8-sig")
    except UnicodeDecodeError as error:
        raise AuditError("Le CSV doit être encodé en UTF-8 pour cet audit BIDMC.") from error

    # newline='' laisse csv gérer lui-même les champs cités et les retours à la ligne.
    reader = csv.reader(StringIO(text, newline=""), strict=True)
    try:
        original_headers = next(reader)
    except (StopIteration, csv.Error) as error:
        raise AuditError("En-tête CSV absent ou illisible.") from error
    headers = [name.strip() for name in original_headers]
    if len(set(headers)) != len(headers) or "" in headers:
        raise AuditError("Les colonnes doivent avoir des noms non vides et non ambigus.")
    for required in (TIME_COLUMN, HR_COLUMN):
        if required not in headers:
            raise AuditError(f"Colonne obligatoire pour cet audit absente : {required}.")
    time_index, hr_index = headers.index(TIME_COLUMN), headers.index(HR_COLUMN)

    counts = {name: Counter() for name in ("time", "hr")}
    issues = []
    first_sample = []
    last_sample = deque(maxlen=sample_size)
    seen_times: dict[Decimal, int] = {}
    hr_values = []
    step_counts: Counter[Decimal] = Counter()
    previous_time = None
    rows_read = structural_errors = duplicate_times = backwards = 0
    irregular_steps = complete_numeric_rows = 0

    try:
        while True:
            line_number = reader.line_num + 1
            try:
                row = next(reader)
            except StopIteration:
                break
            rows_read += 1
            sample = {"line": line_number, "cells": row}
            if len(first_sample) < sample_size:
                first_sample.append(sample)
            last_sample.append(sample)
            if len(row) != len(headers):
                structural_errors += 1
                issues.append({"line": line_number, "field": "row", "code": "column_count",
                               "expected": len(headers), "actual": len(row)})
                previous_time = None
                continue

            parsed = {}
            for field, index in (("time", time_index), ("hr", hr_index)):
                value, problem = read_number(row[index])
                counts[field][problem or "numeric"] += 1
                parsed[field] = value
                if problem:
                    issues.append({"line": line_number, "field": headers[index],
                                   "code": problem, "raw": row[index]})
            time_value, hr_value = parsed["time"], parsed["hr"]
            if hr_value is not None:
                hr_values.append(hr_value)
            if time_value is not None and hr_value is not None:
                complete_numeric_rows += 1
            if time_value is None:
                # Ne pas inventer une transition à travers un temps illisible.
                previous_time = None
                continue
            if time_value in seen_times:
                duplicate_times += 1
                issues.append({"line": line_number, "field": TIME_COLUMN,
                               "code": "duplicate_time", "raw": row[time_index],
                               "first_line": seen_times[time_value]})
            else:
                seen_times[time_value] = line_number
            if previous_time is not None:
                step = time_value - previous_time
                if step < 0:
                    backwards += 1
                    issues.append({"line": line_number, "field": TIME_COLUMN,
                                   "code": "backwards_time", "delta_seconds": float(step)})
                elif step > 0:
                    step_counts[step] += 1
                    if step != interval:
                        irregular_steps += 1
                        issues.append({"line": line_number, "field": TIME_COLUMN,
                                       "code": "unexpected_step", "delta_seconds": float(step)})
            previous_time = time_value
    except csv.Error as error:
        raise AuditError(f"CSV mal formé vers la ligne {reader.line_num} : {error}") from error
    if rows_read == 0:
        raise AuditError("Le CSV contient un en-tête mais aucune ligne de données.")

    # Le tri sert seulement à repérer les trous dans les instants observables.
    # Les désordres restent signalés séparément ; aucune donnée n'est réécrite.
    unique_times = sorted(seen_times)
    first_time = unique_times[0] if unique_times else None
    last_time = unique_times[-1] if unique_times else None
    aligned = bool(unique_times) and all((time - first_time) % interval == 0 for time in unique_times)
    expected_points = int((last_time - first_time) / interval) + 1 if aligned else None
    gaps = []
    for left, right in zip(unique_times, unique_times[1:]):
        delta = right - left
        if delta > interval:
            gaps.append({"after_seconds": float(left), "before_seconds": float(right),
                         "missing_grid_points": int(delta / interval) - 1 if aligned else None})

    def quality(field):
        return {key: counts[field][key] for key in ("numeric", "missing", "non_numeric", "non_finite")}

    return {
        "task": "C3-05", "audit_format_version": 1,
        "source": {"file_name": path.name, "bytes": len(raw_bytes), "sha256": digest,
                   "checksum_verification": checksum},
        "columns": {"original": original_headers, "normalized_names": headers,
                    "selected_time": TIME_COLUMN, "selected_hr": HR_COLUMN,
                    "ignored": [name for name in headers if name not in (TIME_COLUMN, HR_COLUMN)]},
        "rows": {"read": rows_read, "structural_errors": structural_errors,
                 "numeric_time_and_hr": complete_numeric_rows},
        "time": {
            **quality("time"), "unique_instants": len(unique_times),
            "first_seconds": float(first_time) if first_time is not None else None,
            "last_seconds": float(last_time) if last_time is not None else None,
            "span_seconds": float(last_time - first_time) if unique_times else None,
            "expected_interval_seconds": float(interval),
            "positive_steps": {str(step): count for step, count in sorted(step_counts.items())},
            "duplicates": duplicate_times, "backwards_transitions": backwards,
            "unexpected_positive_steps": irregular_steps, "all_on_expected_grid": aligned,
            "expected_grid_points": expected_points,
            "missing_grid_points": expected_points - len(unique_times) if aligned else None,
            "gaps": gaps,
        },
        "hr": {**quality("hr"),
               "minimum_bpm": float(min(hr_values)) if hr_values else None,
               "maximum_bpm": float(max(hr_values)) if hr_values else None,
               "mean_bpm": float(sum(hr_values) / len(hr_values)) if hr_values else None},
        "samples": {"first": first_sample, "last": list(last_sample)},
        "issues": issues,
    }


def markdown_report(report: dict) -> str:
    source, rows, time, hr = (report[key] for key in ("source", "rows", "time", "hr"))
    verified = "Oui" if source["checksum_verification"] else "Non demandée"
    lines = ["# C3-05 — Audit du CSV", "",
             f"Fichier : `{source['file_name']}` ({source['bytes']} octets).", "",
             f"SHA-256 : `{source['sha256']}`.", "",
             f"Correspondance au manifeste fourni : **{verified}**.", "",
             "Lecture hors ligne, sans correction des données et sans import en base.", "",
             "## Colonnes", "",
             f"En-tête lu : `{','.join(report['columns']['original'])}`.", "",
             "Colonnes retenues : **Time [s]** (secondes), **HR** (bpm).",
             f"Autres colonnes ignorées pour les calculs : {', '.join(report['columns']['ignored']) or 'aucune'}.", "",
             "## Échantillons réellement lus", ""]

    def cell(value):
        return str(value).replace("|", "\\|").replace("\r", " ").replace("\n", " ")

    for title, key in (("Début du fichier", "first"), ("Fin du fichier", "last")):
        lines.extend([f"### {title}", "", "| Ligne CSV | " + " | ".join(map(cell, report["columns"]["normalized_names"])) + " |",
                      "| --- | " + " | ".join("---" for _ in report["columns"]["original"]) + " |"])
        for sample in report["samples"][key]:
            lines.append(f"| {sample['line']} | " + " | ".join(map(cell, sample["cells"])) + " |")
        lines.append("")
    lines.extend(["## Lecture complète", "", "| Contrôle | Résultat observé |", "| --- | --- |"])
    checks = [
        ("Lignes de données lues (hors en-tête)", rows["read"]),
        ("Lignes avec un nombre de colonnes incorrect", rows["structural_errors"]),
        ("Lignes avec temps et HR numériques finis", rows["numeric_time_and_hr"]),
        ("Premier / dernier instant (s)", f"{time['first_seconds']} / {time['last_seconds']}"),
        ("Étendue temporelle (s)", time["span_seconds"]),
        ("Intervalle attendu utilisé pour le contrôle (s)", time["expected_interval_seconds"]),
        ("Temps absents / non numériques / non finis", f"{time['missing']} / {time['non_numeric']} / {time['non_finite']}"),
        ("Instants dupliqués / retours en arrière", f"{time['duplicates']} / {time['backwards_transitions']}"),
        ("Pas positifs différents de la cadence attendue", time["unexpected_positive_steps"]),
        ("Points temporels absents sur la grille attendue", time["missing_grid_points"]),
        ("HR absentes / non numériques / non finies", f"{hr['missing']} / {hr['non_numeric']} / {hr['non_finite']}"),
        ("HR minimum / maximum (bpm)", f"{hr['minimum_bpm']} / {hr['maximum_bpm']}"),
        ("HR moyenne (bpm, arrondie pour l'affichage)", round(hr["mean_bpm"], 6) if hr["mean_bpm"] is not None else None),
    ]
    lines.extend(f"| {name} | {value if value is not None else 'Indéterminé'} |" for name, value in checks)
    lines.extend(["", "## Constats détaillés", ""])
    if not report["issues"] and not time["gaps"]:
        lines.append("Aucune anomalie détectée par les contrôles de cet audit.")
    else:
        lines.extend(f"- `{json.dumps(issue, ensure_ascii=False, allow_nan=False)}`" for issue in report["issues"])
        lines.extend(f"- Lacune temporelle : `{json.dumps(gap, allow_nan=False)}`" for gap in time["gaps"])
    lines.extend(["", "## Interprétation", "",
                  "Les valeurs manquantes restent signalées ; elles ne sont ni imputées ni supprimées.",
                  "Les instants uniques sont triés seulement pour rechercher les trous ; les retours",
                  "en arrière sont comptés dans l'ordre original du fichier. Une grille irrégulière",
                  "rend le nombre exact de points temporels manquants indéterminé (`null` dans le JSON).",
                  "Une ligne peut porter plusieurs constats. Ces constats ne constituent pas un bilan",
                  "de lignes acceptées/rejetées pour un import. Aucun seuil clinique n'est appliqué.",
                  "Cet audit décrit ce fichier ; il n'évalue aucun modèle et ne valide pas tous les CSV.", ""])
    return "\n".join(lines)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv_file", type=Path)
    parser.add_argument("--checksum-file", type=Path)
    parser.add_argument("--interval-seconds", default="1", help="Cadence attendue ; BIDMC Numerics : 1 seconde.")
    parser.add_argument("--sample-size", type=int, default=5)
    parser.add_argument("--output", type=Path, help="Rapport JSON ; sinon affiché sur la sortie standard.")
    parser.add_argument("--markdown", type=Path, help="Compte rendu Markdown généré depuis les mêmes résultats.")
    args = parser.parse_args(argv)
    try:
        # Ne jamais écraser le CSV ou le manifeste avec un rapport par erreur.
        inputs = {args.csv_file.resolve()}
        if args.checksum_file:
            inputs.add(args.checksum_file.resolve())
        outputs = [path.resolve() for path in (args.output, args.markdown) if path]
        if any(path in inputs for path in outputs) or len(set(outputs)) != len(outputs):
            raise AuditError("Les rapports doivent avoir des chemins distincts des sources et entre eux.")
        report = audit_file(args.csv_file, interval=Decimal(args.interval_seconds),
                            sample_size=args.sample_size, checksum_file=args.checksum_file)
        json_text = json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False) + "\n"
        for destination, content in ((args.output, json_text),
                                     (args.markdown, markdown_report(report))):
            if destination:
                destination.parent.mkdir(parents=True, exist_ok=True)
                destination.write_text(content, encoding="utf-8")
        if args.output is None:
            print(json_text, end="")
        else:
            print(f"Audit C3-05 : {report['rows']['read']} lignes lues, {len(report['issues'])} constat(s), "
                  f"{len(report['time']['gaps'])} lacune(s) temporelle(s).")
            print(f"JSON : {args.output}")
            if args.markdown:
                print(f"Markdown : {args.markdown}")
        return 0
    except (AuditError, OSError, InvalidOperation, UnicodeError) as error:
        print(f"Audit impossible : {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
