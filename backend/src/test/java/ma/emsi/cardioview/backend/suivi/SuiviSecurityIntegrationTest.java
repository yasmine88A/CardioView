package ma.emsi.cardioview.backend.suivi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.backend.support.IotTestLink;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import ma.emsi.cardioview.simulation.IotProtocol;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

import static ma.emsi.cardioview.backend.domain.Role.OPERATEUR_SUIVI;
import static ma.emsi.cardioview.backend.domain.Role.RESPONSABLE_DONNEES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "cardioview.suivi.allowed-origins=http://localhost:5173"})
@ActiveProfiles("c3-23")
@EnabledIfSystemProperty(named = "cardioview.c323.integration", matches = "true")
class SuiviSecurityIntegrationTest {
    private static final String DB = "cardioview_test_c3_23";
    private static final String ORIGIN = "http://localhost:5173";
    private static final String IOT_TOKEN = (UUID.randomUUID() + UUID.randomUUID().toString()).replace("-", "");
    private static final Duration TIMEOUT = Duration.ofSeconds(8);

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        IsolatedPostgres.configure(registry, DB, 55438);
        registry.add("cardioview.iot-token", () -> IOT_TOKEN);
    }

    @LocalServerPort int port;
    @Autowired AccountProvisioner accounts;
    @Autowired IotGateway iot;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void verifyIsolatedDatabase() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo(DB);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "http://localhost:5174", "https://suivi.example"})
    void rejectsOriginsOutsideTheAllowList(String origin) throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            assertRejected(operator.http, "executionId=" + prepare(operator, 78), origin, 403);
        }
    }

    @Test
    void rejectsMissingOrigin() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            assertRejected(operator.http, "executionId=" + prepare(operator, 78), null, 403);
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"executionId=0", "executionId=-1", "executionId=1&executionId=2",
            "executionId=9223372036854775808"})
    void rejectsAnAmbiguousOrInvalidExecutionId(String query) throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            assertRejected(operator.http, query, ORIGIN, 400);
        }
    }

    @Test
    void requiresAnAuthenticatedOperatorAndConcealsExecutionsOfOtherOwners() throws Exception {
        try (var owner = login(OPERATEUR_SUIVI);
             var stranger = login(OPERATEUR_SUIVI);
             var dataManager = login(RESPONSABLE_DONNEES);
             var anonymous = newClient()) {
            var query = "executionId=" + prepare(owner, 78);
            assertRejected(anonymous, query, ORIGIN, 401);
            assertRejected(dataManager.http, query, ORIGIN, 403);
            assertRejected(stranger.http, query, ORIGIN, 403);
            assertRejected(stranger.http, "executionId=" + Long.MAX_VALUE, ORIGIN, 403);
        }
    }

    @Test
    void isolatesTwoExecutionsAndDeliversRealPointsOnlyAfterRestAndCommit() throws Exception {
        try (var device = connectDevice(true, UnaryOperator.identity()); var operator = login(OPERATEUR_SUIVI)) {
            var simulation = prepare(operator, 78);
            var imported = importAndPrepare(operator);
            try (var replay = open(operator, imported); var sensor = open(operator, simulation)) {
                assertThat(post(operator, "/executions/" + imported + "/demarrer", "", null, false).statusCode())
                        .isEqualTo(403);
                assertThat(get(operator.http, "/executions/" + imported).path("etat").path("etat").asText())
                        .isEqualTo("PREPARED");
                assertThat(post(operator, "/executions/" + imported + "/demarrer", "", null, true).statusCode())
                        .isEqualTo(200);
                var point = replay.nextPoint();
                assertPoint(point, imported, "IMPORTED", "73.25", "0", "FINISHED");
                assertThat(get(operator.http, "/executions/" + imported).path("etat").path("positionCourante").asInt())
                        .isEqualTo(1);

                assertThat(post(operator, "/executions/" + simulation + "/demarrer", "", null, true).statusCode())
                        .isEqualTo(200);
                assertPoint(sensor.nextPoint(), simulation, "SIMULATED", "78.5928", "1", "FINISHED");
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM cardioview.mesure m
                        JOIN cardioview.execution e ON e.seance_id = m.seance_id AND e.id = m.execution_id
                        WHERE e.id = ? AND m.source = 'SIMULATED' AND csv_line_number IS NULL
                          AND m.index_mesure = 0 AND m.bpm = 78.5928
                        """, Long.class, simulation)).isEqualTo(1);
                assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM cardioview.mesure m
                        JOIN cardioview.execution e ON e.seance_id = m.seance_id
                        WHERE e.id = ? AND m.source = 'IMPORTED' AND m.execution_id IS NULL AND m.csv_line_number = 2
                        """, Long.class, imported)).isEqualTo(1);
                assertThat(sensor.messages.poll(150, TimeUnit.MILLISECONDS)).isNull();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusesCommandsOverWebSocketAndLeavesRestProtected(boolean binary) throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                String command = "{\"type\":\"demarrer\"}";
                var sent = binary ? stream.socket.sendBinary(ByteBuffer.wrap(command.getBytes(StandardCharsets.UTF_8)), true)
                        : stream.socket.sendText(command, true);
                sent.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                stream.assertPolicyClose();
                assertThat(get(operator.http, "/executions/" + id).path("etat").path("etat").asText())
                        .isEqualTo("PREPARED");
                assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, false).statusCode())
                        .isEqualTo(403);
            }
        }
    }

    @Test
    void closesIdleSocketAfterLogoutAndRejectsReuseOfTheSession() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                assertThat(post(operator, "/auth/logout", "", null, true).statusCode()).isEqualTo(204);
                stream.assertPolicyClose();
                assertRejected(operator.http, "executionId=" + id, ORIGIN, 401);
            }
        }
    }

    @Test
    void closesWhenTheHttpSessionExpiresDespiteAnOpenSocket() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                var expire = HttpRequest.newBuilder(httpUri("/auth/me")).header("X-Test-Idle-Timeout", "1").build();
                assertThat(operator.http.send(expire, HttpResponse.BodyHandlers.discarding()).statusCode())
                        .isEqualTo(200);
                stream.assertPolicyClose();
                assertRejected(operator.http, "executionId=" + id, ORIGIN, 401);
            }
        }
    }

    @Test
    void closesWhenTheOperatorRoleIsRevokedOnAnOtherwiseActiveAccount() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI, RESPONSABLE_DONNEES)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                assertThat(jdbc.update("""
                        DELETE FROM cardioview.utilisateur_role WHERE utilisateur_id = ?
                           AND role_id = (SELECT id FROM cardioview.role WHERE code = ?)
                        """, operator.id, OPERATEUR_SUIVI)).isEqualTo(1);
                stream.assertPolicyClose();
                assertThat(get(operator.http, "/auth/me").get("roles").get(0).asText())
                        .isEqualTo(RESPONSABLE_DONNEES);
                assertRejected(operator.http, "executionId=" + id, ORIGIN, 403);
            }
        }
    }

    @Test
    void closesAfterAccountDeactivation() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                assertThat(jdbc.update("UPDATE cardioview.utilisateur SET actif = false WHERE id = ?", operator.id))
                        .isEqualTo(1);
                stream.assertPolicyClose();
                assertRejected(operator.http, "executionId=" + id, ORIGIN, 401);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void closesAfterLossOfExecutionOrSessionOwnership(boolean transferExecution) throws Exception {
        try (var owner = login(OPERATEUR_SUIVI); var other = login(OPERATEUR_SUIVI)) {
            var id = prepare(owner, 78);
            try (var stream = open(owner, id)) {
                int changed = transferExecution
                        ? jdbc.update("UPDATE cardioview.execution SET operateur_id = ? WHERE id = ?", other.id, id)
                        : jdbc.update("""
                                UPDATE cardioview.seance SET createur_id = ?
                                WHERE id = (SELECT seance_id FROM cardioview.execution WHERE id = ?)
                                """, other.id, id);
                assertThat(changed).isEqualTo(1);
                stream.assertPolicyClose();
                assertRejected(owner.http, "executionId=" + id, ORIGIN, 403);
                assertRejected(other.http, "executionId=" + id, ORIGIN, 403);
            }
        }
    }

    @Test
    void iotHandshakeRequiresTheMachineTokenAndRejectsBrowserOrigin() throws Exception {
        try (var http = newClient()) {
            assertIotRejected(http, null, null, 401);
            assertIotRejected(http, "incorrect", null, 401);
            assertIotRejected(http, IOT_TOKEN, ORIGIN, 403);
            try (var device = connectDevice(false, UnaryOperator.identity()); var second = new Stream()) {
                second.socket = iotConnect(http, IOT_TOKEN, null, second).get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
                second.assertPolicyClose();
            }
        }
    }

    @Test
    void simulationNeedsAConnectedDeviceAndStopsOnNetworkLoss() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            await(() -> !hasDevice());
            var id = prepare(operator, 78, 6);
            assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, true).statusCode()).isEqualTo(503);
            assertThat(get(operator.http, "/executions/" + id).path("etat").path("etat").asText()).isEqualTo("PREPARED");
            try (var device = connectDevice(false, UnaryOperator.identity()); var stream = open(operator, id)) {
                assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                assertThat(stream.nextPoint().get("position").asInt()).isEqualTo(1);
                device.socket.abort();
                await(() -> stopped(id));
                assertThat(measurementCount(id)).isEqualTo(1);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void malformedOrMissingIotResponseStopsWithoutPersistingOrBroadcasting(boolean wrongExecution) throws Exception {
        UnaryOperator<IotProtocol.Response> reply = response -> wrongExecution
                ? new IotProtocol.Response(response.requestId(), response.seanceId(), response.executionId() + 1,
                        response.index(), response.point(), response.finished())
                : null;
        try (var device = connectDevice(false, reply); var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            try (var stream = open(operator, id)) {
                assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                await(() -> stopped(id));
                assertThat(measurementCount(id)).isZero();
                stream.assertStoppedWithoutPoint();
            }
        }
    }

    @Test
    void duplicateDatabaseIndexRollsBackTheProgressAndDoesNotBroadcast() throws Exception {
        try (var device = connectDevice(false, UnaryOperator.identity()); var operator = login(OPERATEUR_SUIVI)) {
            var id = prepare(operator, 78);
            assertThat(jdbc.update("""
                    INSERT INTO cardioview.mesure(seance_id, execution_id, source, index_mesure, elapsed_seconds, bpm, qualite)
                    SELECT seance_id, id, 'SIMULATED', 0, 1, 75, 'VALIDATED' FROM cardioview.execution WHERE id = ?
                    """, id)).isEqualTo(1);
            try (var stream = open(operator, id)) {
                assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                await(() -> stopped(id));
                assertThat(measurementCount(id)).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT position_courante FROM cardioview.execution WHERE id = ?",
                        Integer.class, id)).isZero();
                stream.assertStoppedWithoutPoint();
            }
        }
    }

    @Test
    void supportsConcurrentSimulationsWithoutMixingBpmOrFollowingAnotherExecution() throws Exception {
        try (var device = connectDevice(false, UnaryOperator.identity()); var operator = login(OPERATEUR_SUIVI)) {
            long first = prepare(operator, 78, 2);
            long second = prepare(operator, 90, 2);
            try (var firstStream = open(operator, first); var secondStream = open(operator, second)) {
                assertThat(post(operator, "/executions/" + first + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                assertThat(post(operator, "/executions/" + second + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                assertPoint(firstStream.nextPoint(), first, "SIMULATED", "78.5928", "1", "RUNNING");
                assertPoint(secondStream.nextPoint(), second, "SIMULATED", "90.684", "1", "RUNNING");
                var lastFirst = firstStream.nextPoint();
                var lastSecond = secondStream.nextPoint();
                assertThat(lastFirst.get("executionId").asLong()).isEqualTo(first);
                assertThat(lastSecond.get("executionId").asLong()).isEqualTo(second);
                assertThat(lastFirst.get("position").asInt()).isEqualTo(2);
                assertThat(lastSecond.get("position").asInt()).isEqualTo(2);
                assertThat(measurementCount(first)).isEqualTo(2);
                assertThat(measurementCount(second)).isEqualTo(2);
            }
        }
    }

    @Test
    void databaseRejectsInventedCsvLinesAndCrossExecutionMeasurements() throws Exception {
        try (var operator = login(OPERATEUR_SUIVI)) {
            var first = prepare(operator, 78);
            var second = prepare(operator, 80);
            var imported = importAndPrepare(operator);
            var insertSimulated = """
                    INSERT INTO cardioview.mesure(seance_id, execution_id, source, index_mesure,
                                                 elapsed_seconds, bpm, qualite, csv_line_number)
                    SELECT seance_id, ?, 'SIMULATED', 0, 1, 75, 'VALIDATED', ?
                    FROM cardioview.execution WHERE id = ?
                    """;
            assertThatThrownBy(() -> jdbc.update(insertSimulated, first, 2L, first))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_mesure_provenance");
            assertThatThrownBy(() -> jdbc.update(insertSimulated, second, null, first))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_mesure_execution_source");
            assertThatThrownBy(() -> jdbc.update(insertSimulated, imported, null, imported))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("violates foreign key constraint");
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO cardioview.mesure(seance_id, source, index_mesure, elapsed_seconds, bpm, qualite)
                    SELECT seance_id, 'IMPORTED', 9, 9, 75, 'VALIDATED' FROM cardioview.execution WHERE id = ?
                    """, imported)).isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_mesure_provenance");
            assertThat(measurementCount(first)).isZero();
            assertThat(measurementCount(second)).isZero();
        }
    }

    @Test
    void finishingBetweenCadencesSendsAStateAndCatchUpAfterTheSocketCloses() throws Exception {
        try (var device = connectDevice(false, UnaryOperator.identity()); var operator = login(OPERATEUR_SUIVI)) {
            var payload = """
                    {"dureeSecondes":3,"intervalleSecondes":2,"scenario":"STABLE","bpmInitial":78,"graine":42}
                    """;
            var result = post(operator, "/simulations", payload, "application/json", true);
            assertThat(result.statusCode()).isEqualTo(201);
            long id = json.readTree(result.body()).path("id").asLong();
            try (var stream = open(operator, id)) {
                assertThat(post(operator, "/executions/" + id + "/demarrer", "", null, true).statusCode()).isEqualTo(200);
                stream.assertState("RUNNING", 0);
                assertPoint(stream.nextPoint(), id, "SIMULATED", "78.5928", "2", "RUNNING");
                stream.assertState("FINISHED", 1);
            }
            try (var reconnected = open(operator, id)) {
                var history = get(operator.http, "/executions/" + id + "/mesures?afterPosition=0&limit=1");
                assertThat(history.path("etat").asText()).isEqualTo("FINISHED");
                assertThat(history.path("nextPosition").asInt()).isEqualTo(1);
                assertThat(history.path("points")).hasSize(1);
                assertThat(history.path("points").get(0).path("position").asInt()).isEqualTo(1);
                assertThat(reconnected.messages).isEmpty();
            }
        }
    }

    private long measurementCount(long id) {
        return jdbc.queryForObject("SELECT count(*) FROM cardioview.mesure WHERE execution_id = ?", Long.class, id);
    }

    private boolean stopped(long id) {
        return "STOPPED".equals(jdbc.queryForObject("SELECT etat FROM cardioview.execution WHERE id = ?", String.class, id));
    }

    private boolean hasDevice() {
        try {
            return iot.requireLink().isAvailable();
        } catch (IotGateway.Unavailable unavailable) {
            return false;
        }
    }

    private static void await(BooleanSupplier check) throws InterruptedException {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!check.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertThat(check.getAsBoolean()).isTrue();
    }

    private IotDevice connectDevice(boolean duplicate, UnaryOperator<IotProtocol.Response> reply) throws Exception {
        await(() -> !hasDevice());
        var device = new IotDevice(duplicate, reply);
        try {
            device.socket = iotConnect(device.http, IOT_TOKEN, null, device).get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            await(this::hasDevice);
            return device;
        } catch (Exception | AssertionError failure) {
            device.close();
            throw failure;
        }
    }

    private void assertIotRejected(HttpClient http, String token, String origin, int status) {
        assertThatThrownBy(() -> iotConnect(http, token, origin, new Stream()).get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(error -> assertThat(((WebSocketHandshakeException) error.getCause()).getResponse().statusCode())
                        .isEqualTo(status));
    }

    private CompletableFuture<WebSocket> iotConnect(HttpClient http, String token, String origin, WebSocket.Listener listener) {
        var request = http.newWebSocketBuilder().connectTimeout(TIMEOUT);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            request.header("Origin", origin);
        }
        return request.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/iot"), listener);
    }

    private final class IotDevice implements WebSocket.Listener, AutoCloseable {
        private final HttpClient http = newClient();
        private final IotTestLink generator = new IotTestLink();
        private final StringBuilder partial = new StringBuilder();
        private final boolean duplicate;
        private final UnaryOperator<IotProtocol.Response> reply;
        private WebSocket socket;

        private IotDevice(boolean duplicate, UnaryOperator<IotProtocol.Response> reply) {
            this.duplicate = duplicate;
            this.reply = reply;
        }

        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override
        public CompletableFuture<?> onText(WebSocket socket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                try {
                    var response = generator.reply(json.readValue(partial.toString(), IotProtocol.Request.class));
                    partial.setLength(0);
                    if (response != null && (response = reply.apply(response)) != null) {
                        String text = json.writeValueAsString(response);
                        var first = socket.sendText(text, true);
                        var sent = duplicate ? first.thenCompose(next -> next.sendText(text, true)) : first;
                        return sent.thenAccept(next -> next.request(1));
                    }
                } catch (Exception failure) {
                    socket.abort();
                    return CompletableFuture.failedFuture(failure);
                }
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override public void close() {
            if (socket != null) {
                socket.abort();
            }
            http.close();
        }
    }

    private void assertPoint(JsonNode point, long id, String source, String bpm, String seconds, String state) {
        assertThat(point.get("executionId").asLong()).isEqualTo(id);
        assertThat(point.get("source").asText()).isEqualTo(source);
        assertThat(point.get("position").asInt()).isEqualTo(1);
        assertThat(point.get("index").isIntegralNumber()).isTrue();
        assertThat(point.get("bpm").decimalValue()).isEqualByComparingTo(bpm);
        assertThat(point.get("elapsedSeconds").decimalValue()).isEqualByComparingTo(seconds);
        assertThat(point.get("etat").asText()).isEqualTo(state);
        assertThat(point.has("operatorId")).isFalse();
    }

    private Client login(String... roles) throws Exception {
        String login = "suivi-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        var id = accounts.create(login, "Test Suivi", password, Set.of(roles)).id();
        var http = newClient();
        var anonymous = new Client(http, get(http, "/auth/csrf"), id);
        String form = "login=" + login + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        var result = post(anonymous, "/auth/login", form, "application/x-www-form-urlencoded", true);
        assertThat(result.statusCode()).isEqualTo(200);
        return new Client(http, get(http, "/auth/csrf"), id);
    }

    private long prepare(Client client, int bpm) throws Exception {
        return prepare(client, bpm, 1);
    }

    private long prepare(Client client, int bpm, int duration) throws Exception {
        var response = post(client, "/simulations", """
                {"dureeSecondes":%d,"intervalleSecondes":1,"scenario":"STABLE","bpmInitial":%d,"graine":42}
                """.formatted(duration, bpm), "application/json", true);
        assertThat(response.statusCode()).isEqualTo(201);
        return json.readTree(response.body()).get("id").asLong();
    }

    private long importAndPrepare(Client client) throws Exception {
        String boundary = UUID.randomUUID().toString();
        var response = post(client, "/seances/import",
                "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"test.csv\""
                        + "\r\nContent-Type: text/csv\r\n\r\nTime [s],HR\r\n0,73.25\r\n--" + boundary + "--\r\n",
                "multipart/form-data; boundary=" + boundary, true);
        assertThat(response.statusCode()).isEqualTo(201);
        long session = json.readTree(response.body()).get("seanceId").asLong();
        var execution = post(client, "/seances/" + session + "/executions", "", null, true);
        assertThat(execution.statusCode()).isEqualTo(201);
        return json.readTree(execution.body()).get("id").asLong();
    }

    private static HttpClient newClient() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT).cookieHandler(new CookieManager()).build();
    }

    private URI httpUri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private JsonNode get(HttpClient http, String path) throws Exception {
        var get = HttpRequest.newBuilder(httpUri(path)).timeout(TIMEOUT).build();
        var response = http.send(get, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }

    private HttpResponse<String> post(Client client, String path, String body, String contentType, boolean csrf)
            throws Exception {
        var request = HttpRequest.newBuilder(httpUri(path)).timeout(TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        if (csrf) {
            request.header(client.csrf.get("headerName").asText(), client.csrf.get("token").asText());
        }
        return client.http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertRejected(HttpClient http, String query, String origin, int status) {
        assertThatThrownBy(() -> connect(http, query, origin, new Stream()).get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(error -> assertThat(((WebSocketHandshakeException) error.getCause()).getResponse().statusCode())
                        .isEqualTo(status));
    }

    private Stream open(Client client, long id) throws Exception {
        var stream = new Stream();
        stream.socket = connect(client.http, "executionId=" + id, ORIGIN, stream)
                .get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        var subscribed = stream.nextMessage();
        assertThat(subscribed.get("type").asText()).isEqualTo("SUBSCRIBED");
        assertThat(subscribed.get("executionId").asLong()).isEqualTo(id);
        return stream;
    }

    private CompletableFuture<WebSocket> connect(HttpClient http, String query, String origin, Stream listener) {
        var request = http.newWebSocketBuilder().connectTimeout(TIMEOUT);
        if (origin != null) {
            request.header("Origin", origin);
        }
        String endpoint = "ws://127.0.0.1:" + port + "/ws/suivi" + (query == null ? "" : "?" + query);
        return request.buildAsync(URI.create(endpoint), listener);
    }

    private record Client(HttpClient http, JsonNode csrf, long id) implements AutoCloseable {
        @Override public void close() { http.close(); }
    }

    private final class Stream implements WebSocket.Listener, AutoCloseable {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket;

        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override public CompletableFuture<Void> onText(WebSocket socket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                messages.add(partial.toString());
                partial.setLength(0);
            }
            socket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override public CompletableFuture<Void> onClose(WebSocket socket, int status, String reason) {
            closed.complete(status);
            return CompletableFuture.completedFuture(null);
        }

        @Override public void onError(WebSocket socket, Throwable error) { closed.completeExceptionally(error); }

        JsonNode nextMessage() throws Exception {
            String message = messages.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            assertThat(message).as("message WebSocket attendu").isNotNull();
            return json.readTree(message);
        }

        JsonNode nextPoint() throws Exception {
            var point = nextMessage();
            while ("STATE".equals(point.path("type").asText())) {
                point = nextMessage();
            }
            assertThat(point.get("type").asText()).isEqualTo("POINT");
            return point;
        }

        void assertStoppedWithoutPoint() throws Exception {
            assertState("RUNNING", 0);
            assertState("STOPPED", 0);
            assertThat(messages.poll(150, TimeUnit.MILLISECONDS)).isNull();
        }

        void assertState(String state, int position) throws Exception {
            var frame = nextMessage();
            assertThat(frame.path("type").asText()).isEqualTo("STATE");
            assertThat(frame.path("etat").asText()).isEqualTo(state);
            assertThat(frame.path("position").asInt()).isEqualTo(position);
        }

        void assertPolicyClose() throws Exception {
            assertThat(closed.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(1008);
            assertThat(messages).isEmpty();
        }

        @Override public void close() {
            if (socket != null) {
                socket.abort();
            }
        }
    }

    @TestConfiguration
    static class ShortIdleSession {
        @Bean
        FilterRegistrationBean<Filter> idleSessionTimeout() {
            Filter filter = (request, response, chain) -> {
                var http = (HttpServletRequest) request;
                if ("1".equals(http.getHeader("X-Test-Idle-Timeout")) && http.getSession(false) != null) {
                    http.getSession(false).setMaxInactiveInterval(1);
                }
                chain.doFilter(request, response);
            };
            var registration = new FilterRegistrationBean<>(filter);
            registration.addUrlPatterns("/auth/me");
            return registration;
        }
    }
}
