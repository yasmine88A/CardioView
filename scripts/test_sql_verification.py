"""Run SQL and REST checks on disposable PostgreSQL; pilotage mode skips protected databases."""
import argparse
import datetime as dt
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import time
import sys
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PORT = 55438
PROJECT = "cardioview-c320-" + uuid.uuid4().hex[:12]
def compose_command(env_file):
    return ["docker", "compose", "--env-file", str(env_file), "-p", PROJECT,
            "-f", str(ROOT / "tests/c3-20/docker-compose.yml")]

STAMP = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%d-%H%M%S")
OUTPUT = ROOT / "tmp/c3-20" / (STAMP + "-" + uuid.uuid4().hex[:6])
OUTPUT.mkdir(parents=True, exist_ok=False)


def save(name, data):
    (OUTPUT / name).write_text(json.dumps(data, indent=2) + "\n", encoding="utf8")


def checked(args, **kwargs):
    return subprocess.run(args, check=True, capture_output=True, **kwargs)


def read_only(container, database, query):
    command = ["docker", "exec", "-i", container, "psql", "-X", "-U", "cardioview",
               "-d", database, "-A", "-t", "-v", "ON_ERROR_STOP=1"]
    result = checked(command, input=("BEGIN READ ONLY;\n" + query + "\nROLLBACK;\n").encode("utf8"))
    lines = result.stdout.decode("utf8").splitlines()
    payloads = [line for line in lines if line.startswith("{")]
    if len(payloads) != 1:
        raise RuntimeError("Expected one JSON SQL result")
    return json.loads(payloads[0]), result.stdout


def protected_snapshot():
    binding = checked(["docker", "port", "cardioview-postgres-1", "5432/tcp"]).stdout.decode().strip()
    if binding != "127.0.0.1:55432":
        raise RuntimeError("Unexpected protected PostgreSQL binding")
    query = (ROOT / "database/verify-protected-postgresql.sql").read_text(encoding="utf8")
    snapshot, _ = read_only("cardioview-postgres-1", "cardioview", query)
    if snapshot["database"] != "cardioview" or snapshot["counts"]["measurements"] != 481:
        raise RuntimeError("Protected historical data requires inspection")
    return snapshot


def run(include_rest, include_pilotage, include_iot_smoke):
    include_pilotage = include_pilotage or include_iot_smoke
    include_rest = include_rest or include_pilotage
    task = "C3-22" if include_iot_smoke else ("Pilotage et suivi" if include_pilotage else ("C3-21" if include_rest else "C3-20"))
    print(task + " evidence: " + str(OUTPUT), flush=True)
    before = None
    if not include_pilotage:
        before = protected_snapshot()
        save("main-before.json", before)

    # Never connect to a listener on the test port that the runner did not create.
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
        if os.name == "nt":
            probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        probe.bind(("127.0.0.1", PORT))
    # The stopped 55434 tmpfs instance must not be inspected, restarted or written.
    demo = {"port": 55434, "status": "NOT_EXECUTED",
            "reason": "Stopped tmpfs container; user requested no touch; 495 measurements not reverified"}
    environment = os.environ.copy()
    env_file = ROOT / ".env"
    if include_pilotage:
        env_file = OUTPUT / "test-compose.env"
        env_file.write_text("# Disposable Compose environment; password comes from the process.\n", encoding="utf8")
        environment["POSTGRES_PASSWORD"] = secrets.token_hex(24)
        environment.pop("SPRING_APPLICATION_JSON", None)
    else:
        for line in env_file.read_text(encoding="utf-8-sig").splitlines():
            if line.startswith("POSTGRES_PASSWORD="):
                environment["POSTGRES_PASSWORD"] = line.split("=", 1)[1]
    compose = compose_command(env_file)
    if not environment.get("POSTGRES_PASSWORD"):
        raise RuntimeError("POSTGRES_PASSWORD required without display")
    environment.update(POSTGRES_HOST="127.0.0.1", POSTGRES_USER="cardioview",
                       TEST_POSTGRES_PORT=str(PORT),
                       SPRING_DATASOURCE_PASSWORD=environment["POSTGRES_PASSWORD"],
                       SPRING_FLYWAY_PASSWORD=environment["POSTGRES_PASSWORD"])
    existing = checked(["docker", "ps", "-aq", "--filter", "label=com.docker.compose.project=" + PROJECT])
    if existing.stdout.strip():
        raise RuntimeError("Disposable project already exists")
    created = False
    summary = None
    try:
        created = True
        with (OUTPUT / "docker-start.log").open("wb") as log:
            started = subprocess.run(compose + ["up", "-d", "--wait", "postgres"], cwd=ROOT,
                                     env=environment, stdout=log, stderr=subprocess.STDOUT)
        if started.returncode:
            raise RuntimeError("Isolated PostgreSQL startup failed; see local log")
        container = checked(compose + ["ps", "-q", "postgres"], cwd=ROOT, env=environment).stdout.decode().strip()
        binding = checked(["docker", "port", container, "5432/tcp"]).stdout.decode().strip()
        if binding != "127.0.0.1:55438":
            raise RuntimeError("Unexpected disposable port")
        info = json.loads(checked(["docker", "inspect", container]).stdout)[0]
        if any(m["Type"] == "volume" for m in info["Mounts"]):
            raise RuntimeError("Expected tmpfs, no persistent volume")
        if info["Config"]["Labels"].get("com.docker.compose.project") != PROJECT:
            raise RuntimeError("Unexpected disposable owner")
        databases = ["cardioview_test_c3_07", "cardioview_test_c3_18", "cardioview_test_c3_19"]
        if include_rest:
            databases.append("cardioview_test_c3_21")
        if include_pilotage:
            databases.extend(["cardioview_test_c3_11", "cardioview_test_c3_23"])
        if include_iot_smoke:
            from iot_smoke import DATABASE
            databases.append(DATABASE)
        for database in databases:
            checked(["docker", "exec", container, "psql", "-X", "-U", "cardioview", "-d", "postgres",
                     "-v", "ON_ERROR_STOP=1", "-c", "CREATE DATABASE " + database])
        url = "jdbc:postgresql://127.0.0.1:55438/cardioview_test_c3_07"
        projects = "backend,iot-simulator" if include_pilotage else "backend"
        maven = ["mvn.cmd" if os.name == "nt" else "mvn", "-B", "-o", "-pl", projects, "-am", "test",
                 "-Dcardioview.integration=true", "-Dcardioview.c318.integration=true",
                 "-Dcardioview.c319.integration=true", "-Dcardioview.c320.integration=true",
                 "-Dcardioview.test.port=55438", "-Dcardioview.c320.evidence=" + str(OUTPUT),
                 "-Dspring.datasource.url=" + url, "-Dspring.datasource.username=cardioview",
                 "-Dspring.flyway.url=" + url, "-Dspring.flyway.user=cardioview"]
        if include_rest:
            maven.append("-Dcardioview.c321.integration=true")
        if include_pilotage:
            maven.extend(["-Dcardioview.c311.integration=true", "-Dcardioview.c323.integration=true",
                          "-Dlogging.level.org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration=ERROR"])
        sample = ROOT / "data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv"
        if sample.exists():
            maven.append("-Dcardioview.csv=" + str(sample))
        print("Running all backend suites on the disposable 55438 server.", flush=True)
        started_at = time.time_ns()
        with (OUTPUT / "backend-tests.log").open("wb") as log:
            result = subprocess.run(maven, cwd=ROOT, env=environment, stdout=log, stderr=subprocess.STDOUT)
        totals = {key: 0 for key in ("tests", "failures", "errors", "skipped")}
        suites = []
        for path in sorted((ROOT / "backend/target/surefire-reports").glob("TEST-*.xml")):
            if path.stat().st_mtime_ns <= started_at:
                continue
            report = ET.parse(path).getroot()
            if not include_pilotage and report.get("name", "").endswith(
                    (".ExecutionPilotageApiIntegrationTest", ".SuiviSecurityIntegrationTest")):
                continue  # Suites opt-in, hors des totaux historiques.
            if not include_rest and report.get("name", "").endswith(".PreparationApiIntegrationTest"):
                continue  # Suite REST opt-in, hors des totaux C3-20.
            counts = {key: int(report.get(key, "0")) for key in totals}
            for key in totals:
                totals[key] += counts[key]
            suites.append({"name": report.get("name").split(".")[-1], **counts})
        save("backend-results.json", {"totals": totals, "suites": suites, "exitCode": result.returncode})
        print("Backend: " + json.dumps(totals), flush=True)
        if result.returncode or totals["failures"] or totals["errors"] or totals["skipped"]:
            raise RuntimeError("Backend verification failed; see local reports")
        iot_totals = None
        if include_pilotage:
            iot_totals = dict.fromkeys(totals, 0)
            for path in (ROOT / "iot-simulator/target/surefire-reports").glob("TEST-*.xml"):
                if path.stat().st_mtime_ns <= started_at:
                    continue
                report = ET.parse(path).getroot()
                for key in iot_totals:
                    iot_totals[key] += int(report.get(key, "0"))
            save("iot-results.json", iot_totals)
            print("IoT: " + json.dumps(iot_totals), flush=True)
            if not iot_totals["tests"] or any(iot_totals[key] for key in ("failures", "errors", "skipped")):
                raise RuntimeError("IoT verification failed; see local reports")

        query = (ROOT / "database/verify-c3-20.sql").read_text(encoding="utf8")
        report, raw = read_only(container, "cardioview_test_c3_20", query)
        (OUTPUT / "psql-output.txt").write_bytes(raw)
        if report != json.loads((OUTPUT / "junit-sql.json").read_text(encoding="utf8")):
            raise RuntimeError("Independent psql result differs from JUnit SQL read")
        save("sql-results.json", report)
        rejections = json.loads((OUTPUT / "constraint-rejections.json").read_text(encoding="utf8"))
        summary = {"task": task, "backend": {"totals": totals, "suites": suites},
                   "isolatedDatabase": {"port": PORT, "tmpfs": True, "freshProject": True},
                   "sql": report, "constraintRejections": rejections,
                   "functionalChecksNotExecuted": [
                       {"check": "REAL_EXECUTION_STOP", "step": "C3-11",
                        "reason": "No stop command or running engine; only supplied STOPPED snapshot persisted"},
                       {"check": "CADENCED_REPLAY", "step": "C3-12",
                        "reason": "Multiple execution records tested, no timed data playback implemented"}],
                   "protectedDatabases": {"55434": demo}}
        if include_pilotage:
            summary["iot"] = iot_totals
            summary["functionalChecksNotExecuted"] = [
                {"check": "REACT_WEBSOCKET_CLIENT", "step": "C3-24", "reason": "React uses the REST controls"}]
            summary["protectedDatabases"] = {str(port): {"contacted": False} for port in (55432, 55434, 55439, 55441)}
        if include_iot_smoke:
            from iot_smoke import run_smoke
            print("Testing packaged backend and IoT simulator on the disposable database.", flush=True)
            with (OUTPUT / "c322-package.log").open("wb") as log:
                subprocess.run([*maven[:6], "package", "-DskipTests"], cwd=ROOT, env=environment,
                               stdout=log, stderr=subprocess.STDOUT, check=True)
            smoke = run_smoke(ROOT, OUTPUT, environment, container, read_only)
            summary["iotSmoke"] = smoke
            save("iot-smoke.json", smoke)
    finally:
        if created:
            with (OUTPUT / "docker-cleanup.log").open("wb") as log:
                removed = subprocess.run(compose + ["down"], cwd=ROOT, env=environment,
                                         stdout=log, stderr=subprocess.STDOUT)
            if removed.returncode:
                raise RuntimeError("Disposable cleanup failed; inspect only the owned project")
            remaining = checked(["docker", "ps", "-aq",
                                 "--filter", "label=com.docker.compose.project=" + PROJECT])
            if remaining.stdout.strip():
                raise RuntimeError("Disposable container still exists")
        if before is not None:
            after = protected_snapshot()
            save("main-after.json", after)
            if after != before:
                raise RuntimeError("Protected principal changed during tests; no repair attempted")
            if summary is not None:
                summary["protectedDatabases"]["55432"] = {
                    "status": "PASSED", "readOnly": True, "unchanged": True,
                    "sessions": after["counts"]["sessions"], "measurements": after["counts"]["measurements"],
                    "migrations": after["migrations"]}
            print("Protected 55432 unchanged (481 measurements). No access to 55434.", flush=True)
        if summary is not None:
            summary["isolatedDatabase"]["removedAfterEvidence"] = True
            save("verification.json", summary)
    print(task + " passed. Disposable server removed; actual results retained locally.", flush=True)


if __name__ == "__main__":
    try:
        parser = argparse.ArgumentParser()
        parser.add_argument("--rest", action="store_true", help="Include the C3-21 REST integration suite")
        parser.add_argument("--pilotage", action="store_true",
                            help="Run C3-11, C3-12, C3-23 and regressions without contacting any protected database")
        parser.add_argument("--iot-smoke", action="store_true",
                            help="Run the isolated suites and the packaged backend / IoT smoke test")
        arguments = parser.parse_args()
        run(arguments.rest, arguments.pilotage, arguments.iot_smoke)
    except Exception as error:
        # Do not print environment, connection strings with credentials or Docker inspect data.
        print(type(error).__name__ + ": " + str(error), file=sys.stderr)
        sys.exit(1)
