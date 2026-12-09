"""Exercise both packaged Spring Boot services on the runner's disposable PostgreSQL."""
from contextlib import contextmanager
from decimal import Decimal
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, ProxyHandler, Request, build_opener


DATABASE = "cardioview_test_c3_22_smoke"
JAVA_FLAGS = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def eventually(check, seconds=10):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        value = check()
        if value:
            return value
        time.sleep(0.1)
    raise RuntimeError("Expected C3-22 smoke condition not observed")


@contextmanager
def service(java, jar, output, env):
    with output.open("wb") as log:
        process = subprocess.Popen(
            [java, "-jar", str(jar), "--server.address=127.0.0.1", "--server.port=0"],
            cwd=output.parent, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
            creationflags=JAVA_FLAGS,
        )
        try:
            def server_port():
                if process.poll() is not None:
                    raise RuntimeError("A smoke service exited; see its local log")
                match = re.search(r"Tomcat started on port (\d+)", output.read_text(encoding="utf8", errors="replace"))
                return int(match.group(1)) if match else None

            port = eventually(server_port, seconds=70)
            client = build_opener(ProxyHandler({}))
            eventually(lambda: http(client, port, "/actuator/health")[0] == 200, seconds=20)
            yield port
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=12)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=12)


def http(client, port, path, data=None, headers=None):
    request = Request(f"http://127.0.0.1:{port}{path}", data=data, headers=headers or {})
    try:
        with client.open(request, timeout=5) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None
    except HTTPError as failure:
        return failure.code, None


def run_smoke(root, output, environment, container, read_only):
    backend = root / "backend/target/backend-0.1.0-SNAPSHOT.jar"
    simulator = root / "iot-simulator/target/iot-simulator-0.1.0-SNAPSHOT.jar"
    java = str(Path(environment["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java"))
    target = "jdbc:postgresql://127.0.0.1:55438/" + DATABASE
    token = secrets.token_urlsafe(48)
    env = dict(environment, SPRING_DATASOURCE_URL=target, SPRING_FLYWAY_URL=target, POSTGRES_DB=DATABASE,
               SPRING_DATASOURCE_USERNAME="cardioview", SPRING_FLYWAY_USER="cardioview",
               CARDIOVIEW_IOT_TOKEN=token, SPRING_PROFILES_ACTIVE="c3-22-smoke")
    binding = subprocess.run(["docker", "port", container, "5432/tcp"], check=True, capture_output=True, text=True)
    if binding.stdout.strip() != "127.0.0.1:55438":
        raise RuntimeError("Unexpected PostgreSQL binding for C3-22 smoke")

    password = secrets.token_urlsafe(24)
    with (output / "c322-account.log").open("wb") as log:
        subprocess.run(
            [java, "-Dloader.main=ma.emsi.cardioview.tools.AccountCli", "-cp", str(backend),
             "org.springframework.boot.loader.launch.PropertiesLauncher", "test-c322", "Test IoT", "OPERATEUR_SUIVI"],
            input=(password + "\n").encode(), stdout=log, stderr=subprocess.STDOUT, env=env, cwd=output,
            creationflags=JAVA_FLAGS, check=True, timeout=80,
        )
    client = build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))

    with service(java, backend, output / "c322-backend.log", env) as port:
        def post(path, data=None, content_type=None):
            status, csrf = http(client, port, "/auth/csrf")
            if status != 200:
                raise RuntimeError("Expected a CSRF token")
            headers = {csrf["headerName"]: csrf["token"]}
            if content_type:
                headers["Content-Type"] = content_type
            return http(client, port, path, data=b"" if data is None else data, headers=headers)

        login = urlencode({"login": "test-c322", "password": password}).encode()
        if post("/auth/login", login, "application/x-www-form-urlencoded")[0] != 200:
            raise RuntimeError("Smoke account could not authenticate")

        def prepare(duration, interval):
            payload = json.dumps(dict(dureeSecondes=duration, intervalleSecondes=interval, scenario="STABLE",
                                      bpmInitial=78, graine=42)).encode()
            status, created = post("/simulations", payload, "application/json")
            if status != 201:
                raise RuntimeError("Unable to prepare a smoke simulation")
            return int(created["id"])

        def state(execution):
            status, snapshot = http(client, port, f"/executions/{execution}")
            if status != 200:
                raise RuntimeError("Unable to read a smoke execution")
            return snapshot["etat"]

        def command(execution, action, expected):
            status, response = post(f"/executions/{execution}/{action}")
            if status != 200 or response["etat"]["etat"] != expected:
                raise RuntimeError(f"Unexpected smoke transition for {action}")
            return response["etat"]["positionCourante"]

        execution = prepare(10, 2)
        if post(f"/executions/{execution}/demarrer")[0] != 503 or state(execution)["etat"] != "PREPARED":
            raise RuntimeError("Simulation started without a connected device")

        iot_env = dict(env, BACKEND_IOT_WS_URL=f"ws://127.0.0.1:{port}/ws/iot")
        with service(java, simulator, output / "c322-simulator.log", iot_env):
            def start():
                status, result = post(f"/executions/{execution}/demarrer")
                if status == 503:
                    return None
                if status != 200 or result["etat"]["etat"] != "RUNNING":
                    raise RuntimeError("Simulation did not start over the real IoT socket")
                return result

            eventually(start)
            eventually(lambda: state(execution)["positionCourante"] == 1)
            position = command(execution, "pause", "PAUSED")
            time.sleep(2.2)
            if position != 1 or state(execution)["positionCourante"] != 1:
                raise RuntimeError("The IoT cursor advanced during the pause")
            if command(execution, "reprendre", "RUNNING") != 1:
                raise RuntimeError("Resume lost the saved position")
            eventually(lambda: state(execution)["positionCourante"] == 2)
            if command(execution, "arreter", "STOPPED") != 2:
                raise RuntimeError("Unexpected final position on stop")

            finished = prepare(3, 2)
            command(finished, "demarrer", "RUNNING")
            eventually(lambda: state(finished)["etat"] == "FINISHED")

    query = f"""
        SELECT jsonb_build_object(
            'database', current_database(),
            'migrations', (SELECT array_agg(version ORDER BY installed_rank)
                           FROM cardioview.flyway_schema_history WHERE success AND version IS NOT NULL),
            'executions', (SELECT jsonb_agg(jsonb_build_object(
                'id', e.id, 'seanceId', e.seance_id, 'etat', e.etat, 'position', e.position_courante,
                'mesures', (SELECT jsonb_agg(jsonb_build_object(
                    'index', m.index_mesure, 'secondes', m.elapsed_seconds::text, 'bpm', m.bpm::text,
                    'source', m.source, 'numeroLigneCsv', m.csv_line_number) ORDER BY m.index_mesure)
                    FROM cardioview.mesure m WHERE m.execution_id = e.id))
                ORDER BY e.id) FROM cardioview.execution e WHERE e.id IN ({execution},{finished})));
    """
    proof, _ = read_only(container, DATABASE, query)
    runs = proof["executions"]
    if (proof["database"] != DATABASE or proof["migrations"] != ["1", "2", "3", "4", "5"]
            or [(run["etat"], run["position"]) for run in runs] != [("STOPPED", 2), ("FINISHED", 1)]
            or [len(run["mesures"]) for run in runs] != [2, 1]):
        raise RuntimeError("Unexpected durable rows at end of C3-22 smoke")
    for run in runs:
        for index, measure in enumerate(run["mesures"]):
            if (measure["index"] != index or Decimal(measure["secondes"]) != (index + 1) * 2
                    or measure["source"] != "SIMULATED" or measure["numeroLigneCsv"] is not None):
                raise RuntimeError("Invalid position or provenance in C3-22 smoke rows")
        if Decimal(run["mesures"][0]["bpm"]) != Decimal("78.5928"):
            raise RuntimeError("Unexpected seeded BPM from the real simulator")
    return proof
