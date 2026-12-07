package ma.emsi.cardioview.backend.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static ma.emsi.cardioview.backend.domain.Role.OPERATEUR_SUIVI;
import static ma.emsi.cardioview.backend.domain.Role.RESPONSABLE_DONNEES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("c3-11")
@EnabledIfSystemProperty(named = "cardioview.c311.integration", matches = "true")
class ExecutionPilotageApiIntegrationTest {
    private static final String DB = "cardioview_test_c3_11";
    private static final LocalDateTime UTC_START = LocalDateTime.of(2026, 12, 7, 10, 0);

    @DynamicPropertySource
    static void targetIsolatedDatabase(DynamicPropertyRegistry registry) {
        IsolatedPostgres.configure(registry, DB, 55438);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountProvisioner accounts;
    @MockitoBean SimulationScheduler scheduler;

    private ManualTime time;

    @BeforeEach
    void configureTimeAndVerifyDatabase() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo(DB);
        time = new ManualTime();
        when(scheduler.nanoTime()).thenAnswer(invocation -> time.now);
        when(scheduler.utcNow()).thenAnswer(invocation -> UTC_START.plusNanos(time.now));
        when(scheduler.schedule(any(Runnable.class), anyLong()))
                .thenAnswer(invocation -> time.schedule(invocation.getArgument(0), invocation.getArgument(1)));
    }

    @Test
    void pausesAndResumesAtTheSameIndexAndRemainingDelay() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 5, 2);

        command(owner, id, "demarrer").andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.etat.etat").value("RUNNING"));
        assertState(owner, id, "RUNNING", 0, UTC_START, null);
        time.advanceTo(Duration.ofMillis(2500));
        assertState(owner, id, "RUNNING", 1, UTC_START, null);

        Runnable alreadyDispatched = time.nextTask();
        command(owner, id, "pause").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(10));
        alreadyDispatched.run();
        assertState(owner, id, "PAUSED", 1, UTC_START, null);

        command(owner, id, "reprendre").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(11499));
        assertState(owner, id, "RUNNING", 1, UTC_START, null);
        time.advanceTo(Duration.ofMillis(11500));
        assertState(owner, id, "RUNNING", 2, UTC_START, null);

        time.advanceTo(Duration.ofMillis(12500));
        assertState(owner, id, "FINISHED", 2, UTC_START, UTC_START.plusNanos(time.now));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM cardioview.mesure m JOIN cardioview.execution e ON e.seance_id = m.seance_id
                WHERE e.id = ?
                """, Long.class, id)).isZero();
        assertTransitionRejected(owner, id, "demarrer");
        assertTransitionRejected(owner, id, "arreter");
    }

    @ParameterizedTest
    @CsvSource({"4,2,2", "2,3,0"})
    void normalEndIncludesThePointAtTheExactBoundaryOrCompletesWithoutPoints(
            int duration, int interval, int count) throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, duration, interval);
        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(duration).minusNanos(1));
        assertState(owner, id, "RUNNING", (duration - 1) / interval, UTC_START, null);
        time.advanceTo(Duration.ofSeconds(duration));
        assertState(owner, id, "FINISHED", count, UTC_START, UTC_START.plusSeconds(duration));
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void stopKeepsPositionAndDiscardsAnyAlreadyDispatchedTask(boolean paused) throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 7, 2);
        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(3));
        Runnable previouslyScheduled = time.nextTask();
        if (paused) {
            command(owner, id, "pause").andExpect(status().isOk());
        }
        command(owner, id, "arreter").andExpect(status().isOk());
        previouslyScheduled.run();
        time.advanceTo(Duration.ofSeconds(20));
        assertState(owner, id, "STOPPED", 1, UTC_START, UTC_START.plusSeconds(3));
        assertTransitionRejected(owner, id, "arreter");
        assertTransitionRejected(owner, id, "reprendre");
    }

    @Test
    void repeatedCommandsAndCommandsFromTheWrongStateDoNotChangeData() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 6, 2);
        for (String illegal : List.of("arreter", "pause", "reprendre")) {
            assertTransitionRejected(owner, id, illegal);
        }
        assertState(owner, id, "PREPARED", 0, null, null);
        command(owner, id, "demarrer").andExpect(status().isOk());
        assertTransitionRejected(owner, id, "demarrer");
        assertTransitionRejected(owner, id, "reprendre");
        command(owner, id, "pause").andExpect(status().isOk());
        assertTransitionRejected(owner, id, "pause");
        command(owner, id, "reprendre").andExpect(status().isOk());
        assertTransitionRejected(owner, id, "reprendre");
        command(owner, id, "arreter").andExpect(status().isOk());
    }

    @Test
    void parallelStartsAndStopsEachHaveExactlyOneSuccess() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 6, 2);
        assertThat(simultaneous(owner, id, "demarrer")).containsExactlyInAnyOrder(200, 409);
        assertThat(time.liveTasks()).isEqualTo(1);
        assertThat(simultaneous(owner, id, "arreter")).containsExactlyInAnyOrder(200, 409);
        assertThat(time.liveTasks()).isZero();
        assertState(owner, id, "STOPPED", 0, UTC_START, UTC_START);
    }

    @Test
    void overlappingSimulationsAdvanceSeparately() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long first = prepare(owner, 6, 2);
        long second = prepare(owner, 3, 1);
        command(owner, first, "demarrer").andExpect(status().isOk());
        command(owner, second, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(1));
        command(owner, first, "pause").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(3));
        assertState(owner, first, "PAUSED", 0, UTC_START, null);
        assertState(owner, second, "FINISHED", 3, UTC_START, UTC_START.plusSeconds(3));
        command(owner, first, "arreter").andExpect(status().isOk());
    }

    @Test
    void checksRoleOwnershipAuthenticationCsrfAndIdentifiers() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        Client other = client(OPERATEUR_SUIVI);
        Client manager = client(RESPONSABLE_DONNEES);
        long id = prepare(owner, 6, 2);
        command(other, id, "demarrer").andExpect(status().isForbidden());
        readExecution(other, id).andExpect(status().isForbidden());
        command(manager, id, "demarrer").andExpect(status().isForbidden());
        readExecution(manager, id).andExpect(status().isForbidden());
        command(owner, Long.MAX_VALUE, "demarrer").andExpect(status().isForbidden());
        send(post("/executions/not-an-id/demarrer"), owner.token()).andExpect(status().isBadRequest());
        command(owner, 0, "demarrer").andExpect(status().isBadRequest());
        mvc.perform(post("/executions/{id}/demarrer", id).session(owner.token().session()))
                .andExpect(status().isForbidden());
        send(post("/executions/{id}/demarrer", id), token(null)).andExpect(status().isUnauthorized());
        send(post("/executions/{id}/analyses", id), owner.token()).andExpect(status().isForbidden());
        assertState(owner, id, "PREPARED", 0, null, null);
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void importedExecutionKeepsItsStateAndMeasurements() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var csv = new MockMultipartFile("file", "c311.csv", "text/csv",
                "Time [s],HR\n0,72\n1,73\n".getBytes(StandardCharsets.UTF_8));
        long session = body(send(multipart("/seances/import").file(csv), owner.token())
                .andExpect(status().isCreated())).path("seanceId").asLong();
        long id = body(send(post("/seances/{id}/executions", session), owner.token())
                .andExpect(status().isCreated())).path("id").asLong();
        command(owner, id, "demarrer").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INCOMPATIBLE_EXECUTION_SOURCE"));
        assertState(owner, id, "PREPARED", 0, null, null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cardioview.mesure WHERE seance_id = ?", Long.class, session))
                .isEqualTo(2);
    }

    @Test
    void interruptedRuntimeMayBeStoppedWithoutChangingTheSavedPosition() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 8, 2);
        jdbc.update("""
                UPDATE cardioview.execution SET etat = 'PAUSED', position_courante = 2, date_debut = ?
                WHERE id = ?
                """, UTC_START.minusSeconds(5), id);
        command(owner, id, "reprendre").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXECUTION_INTERRUPTED"));
        command(owner, id, "arreter").andExpect(status().isOk());
        assertState(owner, id, "STOPPED", 2, UTC_START.minusSeconds(5), UTC_START);
    }

    @Test
    void aSchedulingFailureStopsTheExecutionAndReturnsAnExplicitError() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 6, 2);
        when(scheduler.schedule(any(Runnable.class), anyLong()))
                .thenThrow(new RejectedExecutionException("Fixture C3-11"));
        command(owner, id, "demarrer").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SIMULATION_UNAVAILABLE"));
        assertState(owner, id, "STOPPED", 0, UTC_START, UTC_START);
    }

    @Test
    void aFailedCommitNeverStartsTheScheduler() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 6, 2);
        jdbc.execute("ALTER TABLE cardioview.execution ADD CONSTRAINT c311_test_rollback "
                + "CHECK (id <> " + id + " OR etat <> 'RUNNING')");
        try {
            assertThatThrownBy(() -> command(owner, id, "demarrer"))
                    .hasStackTraceContaining("c311_test_rollback");
            assertState(owner, id, "PREPARED", 0, null, null);
            assertThat(time.liveTasks()).isZero();
        } finally {
            jdbc.execute("ALTER TABLE cardioview.execution DROP CONSTRAINT c311_test_rollback");
        }
    }

    private List<Integer> simultaneous(Client owner, long id, String action) throws Exception {
        var barrier = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> concurrentCommand(owner, id, action, barrier));
            var second = pool.submit(() -> concurrentCommand(owner, id, action, barrier));
            return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private int concurrentCommand(Client owner, long id, String action, CountDownLatch barrier) throws Exception {
        barrier.countDown();
        if (!barrier.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Les deux requêtes ne se sont pas présentées.");
        }
        return command(owner, id, action).andReturn().getResponse().getStatus();
    }

    private void assertTransitionRejected(Client owner, long id, String action) throws Exception {
        command(owner, id, action).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_EXECUTION_TRANSITION"));
    }

    private void assertState(Client owner, long id, String state, int position,
                             LocalDateTime start, LocalDateTime end) throws Exception {
        readExecution(owner, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.etat.etat").value(state))
                .andExpect(jsonPath("$.etat.positionCourante").value(position));
        var persisted = jdbc.queryForMap("""
                SELECT etat, position_courante, date_debut, date_fin FROM cardioview.execution WHERE id = ?
                """, id);
        assertThat(persisted.get("etat")).isEqualTo(state);
        assertThat(persisted.get("position_courante")).isEqualTo(position);
        assertThat(persisted.get("date_debut")).isEqualTo(start == null ? null : java.sql.Timestamp.valueOf(start));
        assertThat(persisted.get("date_fin")).isEqualTo(end == null ? null : java.sql.Timestamp.valueOf(end));
    }

    private long prepare(Client owner, int duration, int interval) throws Exception {
        var request = post("/simulations").contentType(MediaType.APPLICATION_JSON).content("""
                {"dureeSecondes":%d,"intervalleSecondes":%d,"scenario":"STABLE","bpmInitial":78,"graine":42}
                """.formatted(duration, interval));
        return body(send(request, owner.token()).andExpect(status().isCreated())).path("id").asLong();
    }

    private ResultActions readExecution(Client owner, long id) throws Exception {
        return mvc.perform(get("/executions/{id}", id).session(owner.token().session()));
    }

    private ResultActions command(Client owner, long id, String action) throws Exception {
        return send(post("/executions/{id}/{action}", id, action), owner.token());
    }

    private record Token(MockHttpSession session, String header, String value) { }
    private record Client(Token token) { }

    private Token token(MockHttpSession session) throws Exception {
        var request = get("/auth/csrf");
        if (session != null) request.session(session);
        var response = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var data = json.readTree(response.getResponse().getContentAsByteArray());
        return new Token((MockHttpSession) response.getRequest().getSession(false),
                data.path("headerName").asText(), data.path("token").asText());
    }

    private Client client(String role) throws Exception {
        String login = "c311-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        accounts.create(login, "Fixture C3-11", password, Set.of(role));
        var response = send(post("/auth/login").param("login", login).param("password", password), token(null))
                .andExpect(status().isOk()).andReturn();
        return new Client(token((MockHttpSession) response.getRequest().getSession(false)));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Token token) throws Exception {
        return mvc.perform(request.session(token.session()).header(token.header(), token.value()));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private static final class ManualTime {
        private final PriorityQueue<Task> pending = new PriorityQueue<>(Comparator.comparingLong(Task::due));
        private long now;

        CompletableFuture<Void> schedule(Runnable task, long delay) {
            var future = new CompletableFuture<Void>();
            pending.add(new Task(now + delay, task, future));
            return future;
        }

        Runnable nextTask() {
            return pending.element().work();
        }

        long liveTasks() {
            return pending.stream().filter(task -> !task.future().isDone()).count();
        }

        void advanceTo(Duration elapsed) {
            long end = elapsed.toNanos();
            while (!pending.isEmpty() && pending.element().due() <= end) {
                var task = pending.remove();
                now = task.due();
                if (!task.future().isCancelled()) {
                    task.work().run();
                    task.future().complete(null);
                }
            }
            now = end;
        }

        private record Task(long due, Runnable work, CompletableFuture<Void> future) { }
    }
}
