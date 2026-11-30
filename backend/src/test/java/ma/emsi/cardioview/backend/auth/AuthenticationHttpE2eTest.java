package ma.emsi.cardioview.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import static ma.emsi.cardioview.backend.domain.Role.*;
import static org.assertj.core.api.Assertions.*;

/** Vrai Tomcat, vraies requêtes HTTP et vrai PostgreSQL éphémère. Aucun MockMvc. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("integration")
@EnabledIfSystemProperty(named = "cardioview.integration", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthenticationHttpE2eTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountProvisioner provisioner;
    @Autowired ObjectMapper json;
    @Autowired IdleFixture idle;
    private String password;
    private final List<Map<String, Object>> checks = new ArrayList<>();
    private final List<Map<String, Object>> observations = new ArrayList<>();

    /** Fixture de test uniquement : aucun changement du timeout de l'application livrée. */
    static class IdleFixture {
        final AtomicBoolean shortSessions = new AtomicBoolean(false);
        final AtomicInteger observedSeconds = new AtomicInteger();
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class IdleConfiguration {
        @Bean IdleFixture idleFixture() { return new IdleFixture(); }
        @Bean ServletListenerRegistrationBean<HttpSessionListener> testSessionListener(IdleFixture fixture) {
            return new ServletListenerRegistrationBean<>(new HttpSessionListener() {
                @Override public void sessionCreated(HttpSessionEvent event) {
                    if (fixture.shortSessions.get()) event.getSession().setMaxInactiveInterval(5);
                    fixture.observedSeconds.set(event.getSession().getMaxInactiveInterval());
                }
            });
        }
    }

    @BeforeEach void resetOnlyEphemeralDatabase() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("cardioview_test_c3_07");
        jdbc.execute("DROP TRIGGER IF EXISTS force_import_failure ON cardioview.mesure");
        jdbc.execute("DROP FUNCTION IF EXISTS cardioview.force_import_failure()");
        jdbc.execute("TRUNCATE cardioview.mesure, cardioview.seance, cardioview.utilisateur CASCADE");
        idle.shortSessions.set(false);
        password = UUID.randomUUID() + "!C3-17-construit"; // Secret éphémère, pas celui d'un compte local.
    }
    @AfterEach void restoreFixture() { idle.shortSessions.set(false); }

    @AfterAll void writeSanitizedEvidence() throws Exception {
        String destination = System.getProperty("cardioview.securityEvidence");
        if (destination == null) return;
        Path workspace = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        if (workspace.endsWith("backend")) workspace = workspace.getParent();
        Path output = Path.of(destination).toAbsolutePath().normalize();
        if (!output.startsWith(workspace.resolve("docs/security"))) throw new IllegalArgumentException("Destination de preuve hors docs/security.");
        Files.createDirectories(output.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), Map.of(
                "transport", "real HTTP / embedded Tomcat", "database", "cardioview_test_c3_07",
                "checks", checks, "observations", observations,
                "webSocketChannels", "not implemented; subscription tests deferred"));
    }
    private CardioUser.Profile account(String login, String role) {
        return provisioner.create(login, "Compte HTTP construit " + login, password, Set.of(role));
    }
    private JsonNode body(HttpResponse<String> response) throws Exception { return json.readTree(response.body()); }
    private void status(String label, HttpResponse<String> response, int expected) {
        checks.add(Map.of("case", label, "expected", expected, "actual", response.statusCode(), "passed", response.statusCode() == expected));
        assertThat(response.statusCode()).as(label).isEqualTo(expected);
    }
    private long count(String table) { return jdbc.queryForObject("select count(*) from cardioview." + table, Long.class); }
    private record Csrf(String header, String token) { }

    private class Client {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build();
        HttpResponse<String> send(String method, String path, String text, String type, Csrf csrf) throws Exception {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15));
            if (type != null) request.header("Content-Type", type);
            if (csrf != null) request.header(csrf.header(), csrf.token());
            return http.send(request.method(method, text == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(text, StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        HttpResponse<String> get(String path) throws Exception { return send("GET", path, null, null, null); }
        Csrf csrf() throws Exception {
            var response = get("/auth/csrf");
            assertThat(response.statusCode()).isEqualTo(200); // Ne pas publier le corps contenant le jeton.
            var token = body(response);
            return new Csrf(token.get("headerName").asText(), token.get("token").asText());
        }
        HttpResponse<String> login(String login, String secret, Csrf token) throws Exception {
            return send("POST", "/auth/login", "login=" + URLEncoder.encode(login, StandardCharsets.UTF_8)
                    + "&password=" + URLEncoder.encode(secret, StandardCharsets.UTF_8)
                    + "&roles=OPERATEUR_SUIVI", "application/x-www-form-urlencoded", token);
        }
        String sessionId() { return cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals("JSESSIONID")).findFirst().orElseThrow().getValue(); }
        HttpResponse<String> upload(String csv, Csrf token, long forgedOwner) throws Exception {
            String boundary = "cardioview-" + UUID.randomUUID();
            String data = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"constructed.csv\"\r\nContent-Type: text/csv\r\n\r\n"
                    + csv + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"createurId\"\r\n\r\n" + forgedOwner
                    + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"sourceReference\"\r\n\r\nurn:test:c3-17:constructed\r\n--" + boundary + "--\r\n";
            return send("POST", "/seances/import", data, "multipart/form-data; boundary=" + boundary, token);
        }
    }
    private Client connected(String login, String role) throws Exception {
        account(login, role);
        Client client = new Client();
        status("login " + role, client.login(login, password, client.csrf()), 200);
        return client;
    }

    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void realLoginCookieProfileAndSessionRotation(String role) throws Exception {
        var user = account("acteur", role);
        var client = new Client();
        var csrf = client.csrf();
        assertThat(idle.observedSeconds.get()).isEqualTo(1800);
        String previousId = client.sessionId();
        var login = client.login("acteur", password, csrf);
        status("valid login and profile " + role, login, 200);
        assertThat(body(login).get("id").asLong()).isEqualTo(user.id());
        assertThat(body(login).get("roles").size()).isEqualTo(1);
        assertThat(body(login).get("roles").get(0).asText()).isEqualTo(role);
        assertThat(body(login).has("passwordHash") || body(login).has("password")).isFalse();
        boolean rotated = !previousId.equals(client.sessionId());
        assertThat(rotated).isTrue();
        boolean httpOnly = client.cookies.getCookieStore().getCookies().stream().filter(cookie -> cookie.getName().equals("JSESSIONID")).allMatch(HttpCookie::isHttpOnly);
        boolean sameSite = login.headers().allValues("set-cookie").stream().anyMatch(value -> value.toLowerCase(Locale.ROOT).contains("samesite=lax"));
        assertThat(httpOnly && sameSite).isTrue();
        assertThat(login.headers().firstValue("cache-control").orElse("").contains("no-store")).isTrue();
        status("restored profile " + role, client.get("/auth/me"), 200);
        observations.add(Map.of("case", "cookies " + role, "httpOnly", httpOnly, "sameSiteLax", sameSite,
                "sessionIdRotated", rotated, "normalMaxInactiveSeconds", idle.observedSeconds.get()));
    }
    @Test void invalidUnknownAndDisabledCredentialsAreRefusedOverHttp() throws Exception {
        var user = account("acteur", RESPONSABLE_DONNEES);
        var client = new Client();
        var wrong = client.login("acteur", "incorrect-construit", client.csrf());
        status("incorrect password", wrong, 401);
        status("profile after incorrect password", client.get("/auth/me"), 401);
        var unknown = client.login("inconnu", password, client.csrf());
        status("unknown account", unknown, 401);
        jdbc.update("update cardioview.utilisateur set actif=false where id=?", user.id());
        var disabled = client.login("acteur", password, client.csrf());
        status("inactive account", disabled, 401);
        assertThat(wrong.body().equals(unknown.body()) && wrong.body().equals(disabled.body())).isTrue();
    }
    @Test void csrfGuardsLoginImportAndLogoutWithoutCreatingData() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        var client = new Client();
        status("login without CSRF", client.login("acteur", password, null), 403);
        var before = client.csrf();
        status("login with invalid CSRF", client.login("acteur", password, new Csrf(before.header(), "invalide")), 403);
        status("login with valid CSRF", client.login("acteur", password, before), 200);
        status("import without CSRF", client.upload("Time [s],HR\n0,94\n", null, 999999), 403);
        status("import with pre-login CSRF", client.upload("Time [s],HR\n0,94\n", before, 999999), 403);
        status("import with invalid CSRF", client.upload("Time [s],HR\n0,94\n", new Csrf(before.header(), "invalide"), 999999), 403);
        status("logout without CSRF", client.send("POST", "/auth/logout", null, null, null), 403);
        status("profile retained after refused logout", client.get("/auth/me"), 200);
        assertThat(count("seance")).isZero(); assertThat(count("mesure")).isZero();
    }
    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void eachRoleImportsRealMultipartWithOwnerFromSession(String role) throws Exception {
        var client = connected("acteur", role);
        long owner = body(client.get("/auth/me")).get("id").asLong();
        String csv = "Time [s],HR\n0,94\n1,95\n";
        var imported = client.upload(csv, client.csrf(), 999999);
        status("real multipart import " + role, imported, 201);
        long id = body(imported).get("seanceId").asLong();
        assertThat(body(imported).get("createurId").asLong()).isEqualTo(owner);
        assertThat(body(imported).get("rowsInserted").asLong()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select createur_id from cardioview.seance where id=?", Long.class, id)).isEqualTo(owner);
        assertThat(jdbc.queryForList("select bpm::text from cardioview.mesure where seance_id=? order by index_mesure", String.class, id)).containsExactly("94", "95");
        status("own stored report " + role, client.get("/seances/" + id + "/bilan-import"), 200);
        var repeated = client.upload(csv, client.csrf(), 999999);
        status("reimport without new measurements " + role, repeated, 200);
        assertThat(body(repeated).get("rowsInserted").asLong()).isZero();
        status("blocked CSV " + role, client.upload("Time [s],HR\n2,94\n1,95\n", client.csrf(), 999999), 422);
        assertThat(count("seance")).isEqualTo(1); assertThat(count("mesure")).isEqualTo(2);
        observations.add(Map.of("case", "stored data " + role, "sessions", count("seance"), "measurements", count("mesure"), "clientCreatorIgnored", true));
    }
    /** C3-09 : bilan des rejets et lacunes conserve de HTTP jusqu'au JSONB PostgreSQL. */
    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void mixedRowsKeepExactReportProvenanceAndIndicesAcrossHttpReadsAndRetry(String role) throws Exception {
        var client = connected("acteur", role);
        String csv = "Time [s],HR\n0,94\n1,\n2,abc\n3,95\n3,96\n6,97\n";
        var response = client.upload(csv, client.csrf(), 999999);
        status("mixed rows import " + role, response, 201);
        var receipt = body(response);
        var report = receipt.get("validation");
        long id = receipt.get("seanceId").asLong();
        assertThat(receipt.get("rowsInserted").asInt()).isEqualTo(3);
        assertThat(report.get("canProceed").asBoolean()).isTrue();
        assertThat(report.get("allRowsRead").asBoolean()).isTrue();
        assertThat(report.get("rowsRead").asInt()).isEqualTo(6);
        assertThat(report.get("rowsAccepted").asInt()).isEqualTo(3);
        assertThat(report.get("rowsRejected").asInt()).isEqualTo(3);
        assertThat(report.get("blockingErrors").isEmpty()).isTrue();
        assertThat(report.get("rejectedRows").size()).isEqualTo(3);
        String[] codes = {"MISSING_VALUE", "NON_NUMERIC_VALUE", "DUPLICATE_TIME"};
        int[] lines = {3, 4, 6};
        for (int index = 0; index < codes.length; index++) {
            var rejected = report.get("rejectedRows").get(index);
            assertThat(rejected.get("line").asInt()).isEqualTo(lines[index]);
            assertThat(rejected.get("reasons").get(0).get("code").asText()).isEqualTo(codes[index]);
        }
        assertThat(report.get("warnings").size()).isEqualTo(1);
        assertThat(report.get("warnings").get(0).get("code").asText()).isEqualTo("TIME_GAP");
        assertThat(jdbc.queryForList("select index_mesure from cardioview.mesure where seance_id=? order by index_mesure", Integer.class, id))
                .containsExactly(0, 3, 5);
        assertThat(jdbc.queryForList("select csv_line_number from cardioview.mesure where seance_id=? order by index_mesure", Long.class, id))
                .containsExactly(2L, 5L, 7L);
        assertThat(jdbc.queryForList("select elapsed_seconds::text from cardioview.mesure where seance_id=? order by index_mesure", String.class, id))
                .containsExactly("0", "3", "6");
        assertThat(jdbc.queryForList("select bpm::text from cardioview.mesure where seance_id=? order by index_mesure", String.class, id))
                .containsExactly("94", "95", "97");
        assertThat(jdbc.queryForObject("select csv_content from cardioview.seance where id=?", byte[].class, id))
                .isEqualTo(csv.getBytes(StandardCharsets.UTF_8));
        String sqlHash = jdbc.queryForObject("select encode(sha256(csv_content),'hex') from cardioview.seance where id=?", String.class, id);
        assertThat(receipt.get("sha256").asText()).isEqualTo(sqlHash);
        assertThat(bodyOfStoredReport(id)).isEqualTo(report);
        assertThat(jdbc.queryForMap("select nb_lignes_lues,nb_lignes_rejetees,nb_mesures from cardioview.seance where id=?", id))
                .containsEntry("nb_lignes_lues", 6L).containsEntry("nb_lignes_rejetees", 3L).containsEntry("nb_mesures", 3L);
        var reread = client.get("/seances/" + id + "/bilan-import");
        status("stored mixed rows report " + role, reread, 200);
        assertThat(body(reread)).isEqualTo(receipt);
        var repeated = client.upload(csv, client.csrf(), 999999);
        status("mixed rows retry " + role, repeated, 200);
        assertThat(body(repeated).get("status").asText()).isEqualTo("ALREADY_IMPORTED");
        assertThat(body(repeated).get("seanceId").asLong()).isEqualTo(id);
        assertThat(body(repeated).get("rowsInserted").asLong()).isZero();
        assertThat(body(repeated).get("validation")).isEqualTo(report);
        assertThat(bodyOfStoredReport(id)).isEqualTo(report);
        assertThat(count("seance")).isEqualTo(1);
        assertThat(count("mesure")).isEqualTo(3);
    }

    private JsonNode bodyOfStoredReport(long id) throws Exception {
        return json.readTree(jdbc.queryForObject("select bilan_import::text from cardioview.seance where id=?", String.class, id));
    }

    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void eachRoleCannotReadAnotherOwnersOrUnknownSession(String role) throws Exception {
        var owner = connected("proprietaire", role);
        var other = connected("autre", role.equals(RESPONSABLE_DONNEES) ? OPERATEUR_SUIVI : RESPONSABLE_DONNEES);
        var imported = owner.upload("Time [s],HR\n0,94\n", owner.csrf(), 999999);
        status("owner creates session " + role, imported, 201);
        long id = body(imported).get("seanceId").asLong();
        var foreign = other.get("/seances/" + id + "/bilan-import");
        status("foreign session denied " + role, foreign, 403);
        var unknown = other.get("/seances/9223372036854775807/bilan-import");
        status("unknown session denied " + role, unknown, 403);
        assertThat(foreign.body().equals(unknown.body())).isTrue();
    }
    @Test void logoutInvalidatesOldCookieAndGetDoesNotLogout() throws Exception {
        var client = connected("acteur", OPERATEUR_SUIVI);
        String sessionId = client.sessionId();
        status("GET cannot log out", client.get("/auth/logout"), 403);
        status("profile before valid logout", client.get("/auth/me"), 200);
        status("valid POST logout", client.send("POST", "/auth/logout", null, null, client.csrf()), 204);
        status("profile after logout", client.get("/auth/me"), 401);
        var replay = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/auth/me"))
                .timeout(Duration.ofSeconds(10)).header("Cookie", "JSESSIONID=" + sessionId).GET().build(), HttpResponse.BodyHandlers.ofString());
        status("old cookie replay refused", replay, 401);
    }
    @Test void realIdleExpirationWithoutPollingOrLogout() throws Exception {
        idle.shortSessions.set(true);
        var client = connected("acteur", OPERATEUR_SUIVI);
        status("profile before idle period", client.get("/auth/me"), 200);
        int configured = idle.observedSeconds.get();
        assertThat(configured).isEqualTo(5);
        long start = System.nanoTime();
        Thread.sleep(6200); // Aucune requête n'est faite pendant cette vraie période d'inactivité.
        long elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis();
        status("real idle expiration", client.get("/auth/me"), 401);
        status("fresh CSRF does not authenticate expired import", client.upload("Time [s],HR\n0,94\n", client.csrf(), 999999), 401);
        assertThat(count("seance")).isZero(); assertThat(count("mesure")).isZero();
        observations.add(Map.of("case", "natural server idle expiration", "testMaxInactiveSeconds", configured,
                "idleMillis", elapsed, "logoutUsed", false, "requestsDuringIdle", 0, "applicationTimeoutChanged", false));
    }
    @Test void revocationClosesExistingHttpSession() throws Exception {
        var client = connected("acteur", OPERATEUR_SUIVI);
        long id = body(client.get("/auth/me")).get("id").asLong();
        jdbc.update("delete from cardioview.utilisateur_role where utilisateur_id=?", id);
        status("revoked roles close existing session", client.get("/auth/me"), 401);
        status("revoked account cannot reconnect", client.login("acteur", password, client.csrf()), 401);
    }
    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void anonymousAccessAndUnimplementedOperationsAreClosed(String role) throws Exception {
        var anonymous = new Client();
        status("anonymous profile " + role, anonymous.get("/auth/me"), 401);
        status("anonymous import with valid CSRF " + role, anonymous.upload("Time [s],HR\n0,94\n", anonymous.csrf(), 999999), 401);
        var client = connected("acteur", role);
        status("unimplemented operation remains closed " + role,
                client.send("POST", "/executions/1/demarrer", "", "application/x-www-form-urlencoded", client.csrf()), 403);
        status("actuator internals remain private " + role, client.get("/actuator/env"), 403);
        assertThat(count("seance")).isZero();
    }
}
