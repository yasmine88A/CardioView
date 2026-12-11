package ma.emsi.cardioview.backend.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.backend.support.IotTestLink;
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
import java.util.Map;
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
    @MockitoBean ExecutionScheduler scheduler;
    @MockitoBean IotGateway iot;

    private ManualTime time;

    @BeforeEach
    void configureTimeAndVerifyDatabase() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo(DB);
        when(iot.requireLink()).thenReturn(new IotTestLink());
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
                """, Long.class, id)).isEqualTo(2);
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
        send(post("/executions/{id}/analyses", id), owner.token()).andExpect(status().isOk())
                .andExpect(jsonPath("$.arima.status").value("INSUFFICIENT_DATA"));
        assertState(owner, id, "PREPARED", 0, null, null);
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void replaysOriginalTimesValuesAndIndexesWithRejectedCsvRows() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var imported = prepareReplay(owner, """
                Time [s],HR
                0.250,70.125
                0.400,invalid
                1.375,73
                3.125,76
                """);
        var original = originalRows(imported.session());
        assertThat(original).hasSize(3);
        long id = imported.id();

        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(249));
        assertState(owner, id, "RUNNING", 0, UTC_START, null);
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue").doesNotExist());

        time.advanceTo(Duration.ofMillis(250));
        assertState(owner, id, "RUNNING", 1, UTC_START, null);
        readExecution(owner, id)
                .andExpect(jsonPath("$.source").value("IMPORTED"))
                .andExpect(jsonPath("$.derniereMesureRelue.id").value(original.getFirst().get("id")))
                .andExpect(jsonPath("$.derniereMesureRelue.indexMesure").value(0))
                .andExpect(jsonPath("$.derniereMesureRelue.elapsedSeconds").value(0.25))
                .andExpect(jsonPath("$.derniereMesureRelue.bpm").value(70.125))
                .andExpect(jsonPath("$.derniereMesureRelue.csvLineNumber").value(2))
                .andExpect(jsonPath("$.derniereMesureRelue.qualite").value("VALIDATED"));

        time.advanceTo(Duration.ofMillis(1374));
        assertState(owner, id, "RUNNING", 1, UTC_START, null);
        time.advanceTo(Duration.ofMillis(1375));
        assertState(owner, id, "RUNNING", 2, UTC_START, null);
        readExecution(owner, id)
                .andExpect(jsonPath("$.derniereMesureRelue.indexMesure").value(2))
                .andExpect(jsonPath("$.derniereMesureRelue.csvLineNumber").value(4));

        time.advanceTo(Duration.ofMillis(3125));
        assertState(owner, id, "FINISHED", 3, UTC_START, UTC_START.plusNanos(3_125_000_000L));
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue.elapsedSeconds").value(3.125));
        assertTransitionRejected(owner, id, "demarrer");
        assertTransitionRejected(owner, id, "arreter");
        assertThat(originalRows(imported.session())).isEqualTo(original);
    }

    @Test
    void replayAtTimeZeroIncludesTheOnlyPointAndFinishesInTheSameTick() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepareReplay(owner, "Time [s],HR\n0,74\n").id();
        command(owner, id, "demarrer").andExpect(status().isOk());
        assertState(owner, id, "RUNNING", 0, UTC_START, null);

        time.advanceTo(Duration.ZERO);

        assertState(owner, id, "FINISHED", 1, UTC_START, UTC_START);
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue.bpm").value(74));
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void replayPauseKeepsRemainingDelayAndStopFencesOutStaleCallbacks() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepareReplay(owner, "Time [s],HR\n1,72\n2.5,73\n4.25,74\n").id();
        assertTransitionRejected(owner, id, "reprendre");
        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(1500));
        Runnable oldTick = time.nextTask();

        command(owner, id, "pause").andExpect(status().isOk());
        assertTransitionRejected(owner, id, "pause");
        time.advanceTo(Duration.ofMillis(4500));
        oldTick.run();
        assertState(owner, id, "PAUSED", 1, UTC_START, null);

        command(owner, id, "reprendre").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(5499));
        assertState(owner, id, "RUNNING", 1, UTC_START, null);
        time.advanceTo(Duration.ofMillis(5500));
        assertState(owner, id, "RUNNING", 2, UTC_START, null);
        Runnable stoppedTick = time.nextTask();
        command(owner, id, "arreter").andExpect(status().isOk());
        stoppedTick.run();
        time.advanceTo(Duration.ofSeconds(10));

        assertState(owner, id, "STOPPED", 2, UTC_START, UTC_START.plusNanos(5_500_000_000L));
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue.bpm").value(73));
        assertTransitionRejected(owner, id, "reprendre");
    }

    @Test
    void twoReplaysOfOneSessionHaveIndependentCursorsAndRejectConcurrentDuplicateCommands() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var imported = prepareReplay(owner, "Time [s],HR\n1,71\n2,72\n");
        long first = imported.id();
        long second = prepareReplayExecution(owner, imported.session());
        assertThat(simultaneous(owner, first, "demarrer")).containsExactlyInAnyOrder(200, 409);
        time.advanceTo(Duration.ofSeconds(1));
        command(owner, second, "demarrer").andExpect(status().isOk());

        assertState(owner, first, "RUNNING", 1, UTC_START, null);
        assertState(owner, second, "RUNNING", 0, UTC_START.plusSeconds(1), null);
        assertThat(simultaneous(owner, first, "arreter")).containsExactlyInAnyOrder(200, 409);
        time.advanceTo(Duration.ofSeconds(3));

        assertState(owner, first, "STOPPED", 1, UTC_START, UTC_START.plusSeconds(1));
        assertState(owner, second, "FINISHED", 2, UTC_START.plusSeconds(1), UTC_START.plusSeconds(3));
        assertThat(originalRows(imported.session())).hasSize(2);
    }

    @Test
    void recoversInterruptedReplayFromTheLastCommittedPointWithoutDuplicatingIt() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepareReplay(owner, "Time [s],HR\n0.250,72\n1.375,73\n3.125,74\n").id();
        var startedBeforeProcessRestart = UTC_START.minusSeconds(20);
        jdbc.update("""
                UPDATE cardioview.execution SET etat = 'RUNNING', position_courante = 1, date_debut = ?
                WHERE id = ?
                """, startedBeforeProcessRestart, id);
        assertTransitionRejected(owner, id, "reprendre");
        command(owner, id, "pause").andExpect(status().isOk());
        assertState(owner, id, "PAUSED", 1, startedBeforeProcessRestart, null);
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue.bpm").value(72));

        command(owner, id, "reprendre").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(1124));
        assertState(owner, id, "RUNNING", 1, startedBeforeProcessRestart, null);
        time.advanceTo(Duration.ofMillis(1125));
        assertState(owner, id, "RUNNING", 2, startedBeforeProcessRestart, null);
        readExecution(owner, id).andExpect(jsonPath("$.derniereMesureRelue.bpm").value(73));
        time.advanceTo(Duration.ofMillis(2875));
        assertState(owner, id, "FINISHED", 3, startedBeforeProcessRestart, UTC_START.plusNanos(2_875_000_000L));
    }

    @Test
    void emptyImportedSessionCannotStartAndDoesNotAcquireAStartDate() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var empty = prepareReplay(owner, "Time [s],HR\n0,72\n");
        jdbc.update("DELETE FROM cardioview.mesure WHERE seance_id = ?", empty.session());

        command(owner, empty.id(), "demarrer").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLAY_NO_MEASUREMENTS"));
        assertState(owner, empty.id(), "PREPARED", 0, null, null);
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void unrepresentableDeadlineIsRefusedBeforeSavingTheStart() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepareReplay(owner, "Time [s],HR\n0,72\n9223372036.854775808,73\n").id();

        command(owner, id, "demarrer").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLAY_TIMELINE_UNSUPPORTED"));
        assertState(owner, id, "PREPARED", 0, null, null);
    }

    @Test
    void refusesReplayAndLastPointAccessForTheWrongRoleOwnerOrCsrfToken() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        Client other = client(OPERATEUR_SUIVI);
        Client manager = client(RESPONSABLE_DONNEES);
        long id = prepareReplay(owner, "Time [s],HR\n0,72\n1,73\n").id();

        command(other, id, "demarrer").andExpect(status().isForbidden());
        command(manager, id, "demarrer").andExpect(status().isForbidden());
        mvc.perform(post("/executions/{id}/demarrer", id).session(owner.token().session()))
                .andExpect(status().isForbidden());
        assertState(owner, id, "PREPARED", 0, null, null);

        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ZERO);
        readExecution(other, id).andExpect(status().isForbidden());
        readExecution(manager, id).andExpect(status().isForbidden());
        command(other, id, "pause").andExpect(status().isForbidden());
        assertState(owner, id, "RUNNING", 1, UTC_START, null);
        command(owner, id, "arreter").andExpect(status().isOk());
    }

    @Test
    void isolatedSchedulerFailureStopsReplayWithoutModifyingItsSource() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var imported = prepareReplay(owner, "Time [s],HR\n0,72\n1,73\n");
        var original = originalRows(imported.session());
        when(scheduler.schedule(any(Runnable.class), anyLong()))
                .thenThrow(new RejectedExecutionException("Fixture C3-12"));
        command(owner, imported.id(), "demarrer").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("REPLAY_UNAVAILABLE"));
        assertState(owner, imported.id(), "STOPPED", 0, UTC_START, UTC_START);
        assertThat(originalRows(imported.session())).isEqualTo(original);
    }

    private record ImportedPlayback(long session, long id) { }

    @Test
    void measurementPagesFollowPlaybackPositionInsteadOfGappedCsvIndexes() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var imported = prepareReplay(owner, """
                Time [s],HR
                0.25,70.125
                0.4,invalid
                1.375,73
                3.125,76
                """);
        var original = originalRows(imported.session());
        long id = imported.id();
        long secondRun = prepareReplayExecution(owner, imported.session());
        measurementPage(owner, id, 0, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.points").isEmpty()).andExpect(jsonPath("$.nextPosition").value(0));
        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofMillis(1375));
        measurementPage(owner, id, 0, 1).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.source").value("IMPORTED"))
                .andExpect(jsonPath("$.positionCourante").value(2))
                .andExpect(jsonPath("$.nextPosition").value(1))
                .andExpect(jsonPath("$.points.length()").value(1))
                .andExpect(jsonPath("$.points[0].index").value(0))
                .andExpect(jsonPath("$.points[0].bpm").value(70.125));
        measurementPage(owner, id, 1, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextPosition").value(2))
                .andExpect(jsonPath("$.points[0].position").value(2))
                .andExpect(jsonPath("$.points[0].index").value(2))
                .andExpect(jsonPath("$.points[0].elapsedSeconds").value(1.375));
        measurementPage(owner, id, 2, 2).andExpect(status().isOk()).andExpect(jsonPath("$.points").isEmpty());
        measurementPage(owner, secondRun, 0, 2).andExpect(status().isOk()).andExpect(jsonPath("$.points").isEmpty());
        assertThat(originalRows(imported.session())).isEqualTo(original);
    }

    @Test
    void simulatedHistoryIsScopedToTheExecutionAndReflectsTerminalStateWithoutNewBpm() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 5, 2);
        long other = prepare(owner, 5, 2);
        command(owner, id, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(5));
        measurementPage(owner, id, 0, 250).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("SIMULATED"))
                .andExpect(jsonPath("$.etat").value("FINISHED"))
                .andExpect(jsonPath("$.nextPosition").value(2))
                .andExpect(jsonPath("$.points.length()").value(2))
                .andExpect(jsonPath("$.points[0].elapsedSeconds").value(2))
                .andExpect(jsonPath("$.points[0].bpm").value(78.5928))
                .andExpect(jsonPath("$.points[1].position").value(2));
        measurementPage(owner, other, 0, 250).andExpect(status().isOk()).andExpect(jsonPath("$.points").isEmpty());
    }

    @Test
    void legacySimulationsReportMissingPositionsWithoutMakingUpMeasures() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 8, 2);
        jdbc.update("""
                UPDATE cardioview.execution SET etat = 'PAUSED', position_courante = 2, date_debut = ? WHERE id = ?
                """, UTC_START, id);
        measurementPage(owner, id, 0, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.positionCourante").value(2))
                .andExpect(jsonPath("$.nextPosition").value(1))
                .andExpect(jsonPath("$.points").isEmpty());
        measurementPage(owner, id, 1, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.nextPosition").value(2))
                .andExpect(jsonPath("$.points").isEmpty());
    }

    @Test
    void measurementPagesRequireTheOperatorOwnerAndValidatePagination() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 5, 2);
        mvc.perform(get("/executions/{id}/mesures", id)).andExpect(status().isUnauthorized());
        measurementPage(client(RESPONSABLE_DONNEES), id, 0, 1).andExpect(status().isForbidden());
        measurementPage(client(OPERATEUR_SUIVI), id, 0, 1).andExpect(status().isForbidden());
        measurementPage(owner, id, -1, 1).andExpect(status().isBadRequest());
        measurementPage(owner, id, 1, 1).andExpect(status().isBadRequest());
        measurementPage(owner, id, 0, 251).andExpect(status().isBadRequest());
        measurementPage(owner, id, 0, 0).andExpect(status().isBadRequest());
    }

    @Test
    void listsBothOwnedSourcesNewestFirstAndPaginatesWithoutWriting() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var imported = prepareReplay(owner, "Time [s],HR\n0,75\n1,76\n");
        long simulated = prepare(owner, 8, 2);
        command(owner, simulated, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(2));
        command(owner, simulated, "pause").andExpect(status().isOk());
        prepare(client(OPERATEUR_SUIVI), 9, 3);
        String executionsSql = "SELECT * FROM cardioview.execution ORDER BY id";
        var before = jdbc.queryForList(executionsSql);
        var measurements = jdbc.queryForList("SELECT * FROM cardioview.mesure ORDER BY id");

        executionList(owner, 0, 1, null).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(simulated))
                .andExpect(jsonPath("$.content[0].source").value("SIMULATED"))
                .andExpect(jsonPath("$.content[0].etat").value("PAUSED"))
                .andExpect(jsonPath("$.content[0].positionCourante").value(1))
                .andExpect(jsonPath("$.content[0].nomFichier").doesNotExist());
        executionList(owner, 1, 1, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.content[0].source").value("IMPORTED"))
                .andExpect(jsonPath("$.content[0].nomFichier").value("c312.csv"))
                .andExpect(jsonPath("$.content[0].seanceId").value(imported.session()))
                .andExpect(jsonPath("$.content[0].id").value(imported.id()))
                .andExpect(jsonPath("$.content[0].dateCreationSeance").isString());
        executionList(owner, 0, 20, "IMPORTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(imported.id()));
        executionList(owner, 0, 20, "SIMULATED").andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(simulated));
        executionList(owner, 2, 1, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        assertThat(jdbc.queryForList(executionsSql)).isEqualTo(before);
        assertThat(jdbc.queryForList("SELECT * FROM cardioview.mesure ORDER BY id")).isEqualTo(measurements);
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void listingRequiresAnOperatorAndRejectsInvalidFilters() throws Exception {
        mvc.perform(get("/executions")).andExpect(status().isUnauthorized());
        executionList(client(RESPONSABLE_DONNEES), 0, 20, null).andExpect(status().isForbidden());
        Client owner = client(OPERATEUR_SUIVI);
        executionList(owner, -1, 20, null).andExpect(status().isBadRequest());
        executionList(owner, 0, 101, null).andExpect(status().isBadRequest());
        executionList(owner, 0, 20, "UNKNOWN").andExpect(status().isBadRequest());
    }

    private ResultActions executionList(Client owner, int page, int size, String source) throws Exception {
        var request = get("/executions").session(owner.token().session())
                .param("page", String.valueOf(page)).param("size", String.valueOf(size));
        if (source != null) {
            request.param("source", source);
        }
        return mvc.perform(request);
    }

    @Test
    void historyFiltersOriginalCsvWithOnePeriodForTableChartAndTotals() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        var csv = new StringBuilder("Time [s],HR\n");
        for (int i = 0; i < 520; i++) csv.append(i).append(",78.125\n");
        var imported = prepareReplay(owner, csv.toString());
        var before = originalRows(imported.session());

        history(owner, imported.session(), null, "1", "518", 0, 2).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.source").value("IMPORTED"))
                .andExpect(jsonPath("$.nomFichier").value("c312.csv"))
                .andExpect(jsonPath("$.dureeSecondes").value(519))
                .andExpect(jsonPath("$.disponibles").value(518))
                .andExpect(jsonPath("$.manquantes").doesNotExist())
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].elapsedSeconds").value(1))
                .andExpect(jsonPath("$.content[0].csvLineNumber").value(3))
                .andExpect(jsonPath("$.content[0].bpm").value(78.125))
                .andExpect(jsonPath("$.content[0].qualite").value("VALIDATED"))
                .andExpect(jsonPath("$.courbe[0].elapsedSeconds").value(1))
                .andExpect(jsonPath("$.courbe[-1].elapsedSeconds").value(518));
        history(owner, imported.session(), null, "1", "518", 1, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].elapsedSeconds").value(3))
                .andExpect(jsonPath("$.disponibles").value(518));
        history(owner, imported.session(), null, "1.1", "1.9", 0, 20).andExpect(status().isOk())
                .andExpect(jsonPath("$.disponibles").value(0))
                .andExpect(jsonPath("$.courbe").isEmpty());
        history(owner, imported.session(), imported.id(), "0", "1", 0, 20).andExpect(status().isBadRequest());
        history(owner, imported.session(), null, "3", "2", 0, 20).andExpect(status().isBadRequest());
        history(owner, imported.session(), null, "0", "520", 0, 20).andExpect(status().isBadRequest());
        history(client(OPERATEUR_SUIVI), imported.session(), null, "0", "1", 0, 20).andExpect(status().isForbidden());
        history(client(RESPONSABLE_DONNEES), imported.session(), null, "0", "1", 0, 20).andExpect(status().isForbidden());
        mvc.perform(get("/seances/{id}/historique", imported.session())).andExpect(status().isUnauthorized());
        assertThat(originalRows(imported.session())).isEqualTo(before);
        assertThat(time.liveTasks()).isZero();
    }

    @Test
    void historyScopesSimulatedPointsToTheRequestedExecutionAndCountsReachedSlots() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long first = prepare(owner, 6, 2);
        long second = prepare(owner, 6, 3);
        long session = jdbc.queryForObject("SELECT seance_id FROM cardioview.execution WHERE id=?", Long.class, first);
        long other = jdbc.queryForObject("SELECT seance_id FROM cardioview.execution WHERE id=?", Long.class, second);
        history(owner, session, second, "0", "3", 0, 20).andExpect(status().isForbidden());
        jdbc.update("UPDATE cardioview.execution SET seance_id=? WHERE id=?", session, second);
        command(owner, first, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(2));
        command(owner, first, "arreter").andExpect(status().isOk());
        command(owner, second, "demarrer").andExpect(status().isOk());
        time.advanceTo(Duration.ofSeconds(8));
        jdbc.update("DELETE FROM cardioview.mesure WHERE execution_id=? AND elapsed_seconds=3", second);
        var before = jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id=? ORDER BY id", session);

        history(owner, session, first, "0", "6", 0, 20).andExpect(status().isOk())
                .andExpect(jsonPath("$.disponibles").value(1))
                .andExpect(jsonPath("$.manquantes").value(0))
                .andExpect(jsonPath("$.content[0].elapsedSeconds").value(2));
        history(owner, session, second, "3", "6", 0, 20).andExpect(status().isOk())
                .andExpect(jsonPath("$.disponibles").value(1))
                .andExpect(jsonPath("$.manquantes").value(1))
                .andExpect(jsonPath("$.content[0].elapsedSeconds").value(6))
                .andExpect(jsonPath("$.content[0].csvLineNumber").doesNotExist())
                .andExpect(jsonPath("$.courbe[0].elapsedSeconds").value(6));
        history(owner, session, null, "0", "6", 0, 20).andExpect(status().isBadRequest());
        history(owner, other, second, "0", "6", 0, 20).andExpect(status().isForbidden());
        mvc.perform(get("/executions").session(owner.token().session())
                .param("source", "SIMULATED").param("seanceId", String.valueOf(session)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(2));
        assertThat(jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id=? ORDER BY id", session)).isEqualTo(before);
    }

    private ResultActions history(Client owner, long id, Long execution, String from, String to, int page, int size)
            throws Exception {
        var request = get("/seances/{id}/historique", id).session(owner.token().session())
                .param("debut", from).param("fin", to).param("page", String.valueOf(page)).param("size", String.valueOf(size));
        if (execution != null) request.param("executionId", String.valueOf(execution));
        return mvc.perform(request);
    }

    private ResultActions measurementPage(Client owner, long id, int afterPosition, int limit) throws Exception {
        return mvc.perform(get("/executions/{id}/mesures", id).session(owner.token().session())
                .param("afterPosition", String.valueOf(afterPosition)).param("limit", String.valueOf(limit)));
    }

    private ImportedPlayback prepareReplay(Client owner, String csvText) throws Exception {
        var file = new MockMultipartFile("file", "c312.csv", "text/csv", csvText.getBytes(StandardCharsets.UTF_8));
        long session = body(send(multipart("/seances/import").file(file), owner.token())
                .andExpect(status().isCreated())).path("seanceId").asLong();
        return new ImportedPlayback(session, prepareReplayExecution(owner, session));
    }

    private long prepareReplayExecution(Client owner, long session) throws Exception {
        return body(send(post("/seances/{id}/executions", session), owner.token())
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private List<Map<String, Object>> originalRows(long session) {
        return jdbc.queryForList("""
                SELECT id, index_mesure, elapsed_seconds, bpm, qualite, csv_line_number
                FROM cardioview.mesure WHERE seance_id = ? ORDER BY elapsed_seconds
                """, session);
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
    void anUnavailableIotLinkLeavesTheExecutionPreparedWithoutScheduling() throws Exception {
        Client owner = client(OPERATEUR_SUIVI);
        long id = prepare(owner, 6, 2);
        when(iot.requireLink()).thenThrow(new IotGateway.Unavailable());

        command(owner, id, "demarrer").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("IOT_UNAVAILABLE"));
        assertState(owner, id, "PREPARED", 0, null, null);
        assertThat(time.liveTasks()).isZero();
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
