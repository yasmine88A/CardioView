package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.auth.*;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.importation.CsvImportReceipt;
import ma.emsi.cardioview.backend.persistence.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static ma.emsi.cardioview.backend.domain.Role.*;
import static org.assertj.core.api.Assertions.*;

/** Aucun @Transactional englobant : commits et rollbacks réels, fixtures uniques, aucun TRUNCATE. */
@SpringBootTest
@ActiveProfiles("c3-19")
@EnabledIfSystemProperty(named = "cardioview.c319.integration", matches = "true")
class ExecutionServiceIntegrationTest {
    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        IsolatedPostgres.configure(properties, "cardioview_test_c3_19", 55437);
    }

    @Autowired ExecutionService service;
    @Autowired AuthorizedImportService imports;
    @Autowired UtilisateurRepository users;
    @Autowired RoleRepository roles;
    @Autowired SeanceRepository sessions;
    @Autowired JdbcTemplate jdbc;
    private Utilisateur operator;
    private Utilisateur other;
    private Utilisateur responsible;
    private static final String CSV = "Time [s],HR\n0,94\n1,\n2,abc\n3,95\n3,96\n4,96\n6,97\n";
    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123456000);

    @BeforeEach
    void fixturesOnlyOnIsolatedDatabase() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("cardioview_test_c3_19");
        operator = account(OPERATEUR_SUIVI);
        other = account(OPERATEUR_SUIVI);
        responsible = account(RESPONSABLE_DONNEES);
        authenticate(operator);
    }

    @AfterEach
    void clearAuthentication() { SecurityContextHolder.clearContext(); }

    private Utilisateur account(String... codes) {
        var assigned = Arrays.stream(codes).map(code -> roles.findByCode(code).orElseThrow()).toList();
        // Principal de test de service, pas de connexion HTTP ni de mot de passe utilisable.
        return users.saveAndFlush(new Utilisateur("Fixture C3-19", "c319-" + UUID.randomUUID(),
                "{disabled}", true, assigned));
    }

    private void authenticate(Utilisateur user) {
        var principal = new CardioUser(user);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }

    private SimulationParameters parameters() {
        return new SimulationParameters(120, 2, ScenarioSimulation.STABLE, new BigDecimal("75.125"), 42L);
    }

    private CsvImportReceipt imported() {
        return imports.importCsv(new ByteArrayInputStream(CSV.getBytes(StandardCharsets.UTF_8)),
                "c3-06-mixed.csv", "urn:test:c3-19");
    }

    private ExecutionView prepared() { return service.prepareSimulation(parameters()); }
    private ExecutionSnapshot running(int position) { return new ExecutionSnapshot(EtatExecution.RUNNING, position, START, null); }
    private ExecutionView started(ExecutionView prepared) {
        return service.saveState(prepared.id(), prepared.etat(), running(0));
    }

    private Map<String, String> businessSnapshot() {
        var result = new TreeMap<String, String>();
        for (String table : List.of("seance", "mesure", "configuration_simulation", "execution", "resultat_modele")) {
            result.put(table, jdbc.queryForObject("select md5(coalesce(string_agg(row_data,E'\\n' order by row_data),'')) "
                    + "from (select to_jsonb(t)::text row_data from cardioview." + table + " t) snapshot", String.class));
        }
        return result;
    }

    @Test
    void commitsSimulationConfigurationAndPreparedExecutionTogether() {
        var run = prepared();
        assertThat(run.id()).isNotNull();
        assertThat(run.operateurId()).isEqualTo(operator.getId());
        assertThat(run.source()).isEqualTo(SourceType.SIMULATED);
        assertThat(run.etat()).isEqualTo(new ExecutionSnapshot(EtatExecution.PREPARED, 0, null, null));
        assertThat(run.configuration()).isEqualTo(parameters());
        assertThat(run.bilanImport()).isNull();
        var session = sessions.findById(run.seanceId()).orElseThrow();
        assertThat(session.getCreateur().getId()).isEqualTo(operator.getId());
        assertThat(session.getSource()).isEqualTo(SourceType.SIMULATED);
        assertThat(session.getDateCreation()).isNotNull();
        assertThat(session.getCsvContent()).isNull();
        assertThat(session.getNomFichier()).isNull();
        assertThat(session.getCsvSha256()).isNull();
        assertThat(session.getNbMesures()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cardioview.mesure where seance_id=?", Long.class,
                run.seanceId())).isZero();
        assertThat(service.read(run.id())).isEqualTo(run);
    }

    @Test
    void optionalSeedAndSeparateSimulationSourcesArePreserved() {
        var parameters = new SimulationParameters(10, 1, ScenarioSimulation.BAISSE, BigDecimal.TEN, null);
        var first = service.prepareSimulation(parameters);
        var second = service.prepareSimulation(parameters);
        assertThat(first.seanceId()).isNotEqualTo(second.seanceId());
        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(service.read(first.id()).configuration()).isEqualTo(parameters);
    }

    @Test
    void multipleImportedExecutionsReuseExactOriginalArchiveReportAndMeasurements() {
        var receipt = imported();
        var before = jdbc.queryForMap("select to_jsonb(s)::text session from cardioview.seance s where id=?", receipt.seanceId());
        var measures = jdbc.queryForList("select to_jsonb(m)::text from cardioview.mesure m where seance_id=? order by index_mesure", String.class, receipt.seanceId());
        var first = service.prepareImportedExecution(receipt.seanceId());
        var second = service.prepareImportedExecution(receipt.seanceId());
        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(first.seanceId()).isEqualTo(second.seanceId()).isEqualTo(receipt.seanceId());
        assertThat(first.source()).isEqualTo(SourceType.IMPORTED);
        assertThat(first.configuration()).isNull();
        assertThat(first.bilanImport()).isEqualTo(receipt.validation());
        assertThat(first.bilanImport().rowsRead()).isEqualTo(7);
        assertThat(first.bilanImport().rowsAccepted()).isEqualTo(4);
        assertThat(first.bilanImport().rowsRejected()).isEqualTo(3);
        started(first);
        assertThat(service.read(second.id()).etat().etat()).isEqualTo(EtatExecution.PREPARED);
        assertThat(jdbc.queryForMap("select to_jsonb(s)::text session from cardioview.seance s where id=?", receipt.seanceId())).isEqualTo(before);
        assertThat(jdbc.queryForList("select to_jsonb(m)::text from cardioview.mesure m where seance_id=? order by index_mesure", String.class, receipt.seanceId())).isEqualTo(measures);
        assertThat(imports.bilan(receipt.seanceId()).validation()).isEqualTo(receipt.validation());
        assertThat(imported().status()).isEqualTo(CsvImportReceipt.Status.ALREADY_IMPORTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOPPED", "FINISHED"})
    void statePositionAndDatesCommitAndRoundTripWithoutAnyGeneratedMeasure(String terminal) {
        var run = started(prepared());
        run = service.saveState(run.id(), run.etat(), running(3));
        var end = new ExecutionSnapshot(EtatExecution.valueOf(terminal), 4, START, START.plusSeconds(4));
        var result = service.saveState(run.id(), run.etat(), end);
        assertThat(service.read(run.id()).etat()).isEqualTo(end);
        assertThat(result.etat()).isEqualTo(end);
        assertThat(jdbc.queryForObject("select count(*) from cardioview.mesure where seance_id=?", Long.class,
                run.seanceId())).isZero();
        assertThat(service.saveState(run.id(), end, end).etat()).isEqualTo(end);
    }

    @Test
    void pauseAndResumePreserveCursorAndOriginalStartDate() {
        var run = started(prepared());
        run = service.saveState(run.id(), run.etat(), running(3));
        var paused = new ExecutionSnapshot(EtatExecution.PAUSED, 3, START, null);
        run = service.saveState(run.id(), run.etat(), paused);
        run = service.saveState(run.id(), run.etat(), running(3));
        assertThat(service.read(run.id()).etat()).isEqualTo(running(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"preparedToPaused", "backwardPosition", "changedStart", "advanceWhilePaused",
            "resumeSkippingPosition", "returnToPrepared", "rewriteTerminal"})
    void invalidSnapshotsCannotChangeStoredExecution(String scenario) {
        var run = prepared();
        ExecutionSnapshot next;
        switch (scenario) {
            case "preparedToPaused" -> next = new ExecutionSnapshot(EtatExecution.PAUSED, 0, START, null);
            case "returnToPrepared" -> {
                run = started(run);
                next = new ExecutionSnapshot(EtatExecution.PREPARED, 0, null, null);
            }
            case "rewriteTerminal" -> {
                run = started(run);
                var end = new ExecutionSnapshot(EtatExecution.STOPPED, 0, START, START.plusSeconds(1));
                run = service.saveState(run.id(), run.etat(), end);
                next = new ExecutionSnapshot(EtatExecution.FINISHED, 0, START, START.plusSeconds(2));
            }
            default -> {
                run = started(run);
                run = service.saveState(run.id(), run.etat(), running(3));
                if (scenario.equals("advanceWhilePaused") || scenario.equals("resumeSkippingPosition")) {
                    var paused = new ExecutionSnapshot(EtatExecution.PAUSED, 3, START, null);
                    run = service.saveState(run.id(), run.etat(), paused);
                    next = new ExecutionSnapshot(scenario.equals("advanceWhilePaused") ? EtatExecution.PAUSED : EtatExecution.RUNNING, 4, START, null);
                } else if (scenario.equals("changedStart")) {
                    next = new ExecutionSnapshot(EtatExecution.RUNNING, 3, START.plusSeconds(1), null);
                } else { next = running(2); }
            }
        }
        var initial = run;
        assertThatThrownBy(() -> service.saveState(initial.id(), initial.etat(), next)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.read(initial.id())).isEqualTo(initial);
    }

    @ParameterizedTest
    @ValueSource(strings = {"duration", "interval", "bpm", "scenario", "nullBpm", "nullParameters"})
    void invalidSimulationParametersLeaveNoPartialSourceOrConfiguration(String invalid) {
        var parameters = switch (invalid) {
            case "duration" -> new SimulationParameters(0, 1, ScenarioSimulation.STABLE, BigDecimal.TEN, null);
            case "interval" -> new SimulationParameters(10, 0, ScenarioSimulation.STABLE, BigDecimal.TEN, null);
            case "bpm" -> new SimulationParameters(10, 1, ScenarioSimulation.STABLE, BigDecimal.ZERO, null);
            case "scenario" -> new SimulationParameters(10, 1, null, BigDecimal.TEN, null);
            case "nullBpm" -> new SimulationParameters(10, 1, ScenarioSimulation.STABLE, null, null);
            default -> null;
        };
        var before = businessSnapshot();
        assertThatThrownBy(() -> service.prepareSimulation(parameters)).isInstanceOf(IllegalArgumentException.class);
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    private void assertAllServiceCallsDenied(ExecutionView run, Long importedId, Class<? extends Throwable> type) {
        var before = businessSnapshot();
        assertThatThrownBy(() -> prepared()).isInstanceOf(type);
        assertThatThrownBy(() -> service.prepareImportedExecution(importedId)).isInstanceOf(type);
        assertThatThrownBy(() -> service.read(run.id())).isInstanceOf(type);
        assertThatThrownBy(() -> service.saveState(run.id(), run.etat(), running(0))).isInstanceOf(type);
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    @Test
    void responsibleKeepsImportAndReportAccessButCannotUseExecutionServices() {
        var run = prepared();
        authenticate(responsible);
        var receipt = imported();
        assertThat(imports.bilan(receipt.seanceId()).validation()).isEqualTo(receipt.validation());
        assertAllServiceCallsDenied(run, receipt.seanceId(), AccessDeniedException.class);
    }

    @Test
    void anonymousCannotAccessAnyService() {
        var run = prepared();
        var importedId = imported().seanceId();
        SecurityContextHolder.clearContext();
        assertAllServiceCallsDenied(run, importedId, AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void genericPrincipalEvenWithOperatorAuthorityCannotImpersonateAccount() {
        var run = prepared();
        var importedId = imported().seanceId();
        var fake = new org.springframework.security.core.userdetails.User("fixture", "{disabled}",
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_OPERATEUR_SUIVI")));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(fake, null, fake.getAuthorities()));
        assertAllServiceCallsDenied(run, importedId, AccessDeniedException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inactive", "revokedRole"})
    void staleAuthenticatedPrincipalIsCheckedAgainstCurrentAccount(String change) {
        var run = prepared();
        var importedId = imported().seanceId();
        if (change.equals("inactive")) { jdbc.update("update cardioview.utilisateur set actif=false where id=?", operator.getId()); }
        else { jdbc.update("delete from cardioview.utilisateur_role where utilisateur_id=?", operator.getId()); }
        assertAllServiceCallsDenied(run, importedId, AccessDeniedException.class);
    }

    @Test
    void anotherOperatorCannotReadOrWriteExecutionsOrUseForeignSession() {
        var run = prepared();
        var session = imported().seanceId();
        authenticate(other);
        var before = businessSnapshot();
        assertThatThrownBy(() -> service.prepareImportedExecution(session)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.read(run.id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.saveState(run.id(), run.etat(), running(0))).isInstanceOf(AccessDeniedException.class);
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    @Test
    void dualRoleOperatorIsAllowedAndMissingIdsDoNotLeakResources() {
        var both = account(RESPONSABLE_DONNEES, OPERATEUR_SUIVI);
        authenticate(both);
        assertThat(prepared().operateurId()).isEqualTo(both.getId());
        assertThatThrownBy(() -> service.read(-1L)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.prepareImportedExecution(-1L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void simulatedSourceCannotBeMistakenForAnImportedSession() {
        var run = prepared();
        var before = businessSnapshot();
        assertThatThrownBy(() -> service.prepareImportedExecution(run.seanceId())).isInstanceOf(IllegalArgumentException.class);
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    @Test
    void outdatedExpectedSnapshotIsRejectedWithoutLosingCurrentProgress() {
        var original = prepared();
        var current = started(original);
        assertThatThrownBy(() -> service.saveState(current.id(), original.etat(), running(1)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(service.read(current.id())).isEqualTo(current);
    }

    @Test
    void concurrentSnapshotsProduceOneCommitAndOneConflict() throws Exception {
        var run = started(prepared());
        var barrier = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<Boolean>>();
            for (int position : List.of(1, 2)) {
                futures.add(executor.submit(() -> {
                    authenticate(operator);
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        service.saveState(run.id(), run.etat(), running(position));
                        return true;
                    } catch (ObjectOptimisticLockingFailureException conflict) { return false; }
                    finally { SecurityContextHolder.clearContext(); }
                }));
            }
            int committed = 0;
            for (var future : futures) { if (future.get(20, TimeUnit.SECONDS)) { committed++; } }
            assertThat(committed).isEqualTo(1);
            assertThat(service.read(run.id()).etat().positionCourante()).isIn(1, 2);
        } finally { executor.shutdownNow(); }
    }

    private void failureTrigger(String event, String checks, Runnable action) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String function = "c319_failure_" + suffix;
        String trigger = "c319_trigger_" + suffix;
        jdbc.execute("CREATE FUNCTION cardioview." + function + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + checks + " RAISE EXCEPTION 'Forced C3-19 transaction failure'; END $$");
        jdbc.execute("CREATE TRIGGER " + trigger + " BEFORE " + event + " ON cardioview.execution "
                + "FOR EACH ROW WHEN (NEW.operateur_id=" + operator.getId() + ") EXECUTE FUNCTION cardioview." + function + "()");
        try { action.run(); }
        finally {
            jdbc.execute("DROP TRIGGER " + trigger + " ON cardioview.execution");
            jdbc.execute("DROP FUNCTION cardioview." + function + "()");
        }
    }

    @Test
    void sqlFailureAfterSessionAndConfigurationInsertionRollsBackAllThree() {
        var before = businessSnapshot();
        String checks = "IF NOT EXISTS(SELECT 1 FROM cardioview.seance WHERE id=NEW.seance_id) "
                + "OR NOT EXISTS(SELECT 1 FROM cardioview.configuration_simulation WHERE id=NEW.configuration_simulation_id) "
                + "THEN RAISE EXCEPTION 'Persisted prerequisite not observed'; END IF;";
        failureTrigger("INSERT", checks, () ->
                assertThatThrownBy(() -> prepared()).isInstanceOf(DataAccessException.class)
                        .hasStackTraceContaining("Forced C3-19 transaction failure"));
        assertThat(businessSnapshot()).isEqualTo(before);
    }

    @Test
    void sqlFailureDuringStateUpdateRollsBackTheRecordedSnapshot() {
        var run = started(prepared());
        var before = businessSnapshot();
        failureTrigger("UPDATE", "", () ->
                assertThatThrownBy(() -> service.saveState(run.id(), run.etat(), running(1)))
                        .isInstanceOf(DataAccessException.class)
                        .hasStackTraceContaining("Forced C3-19 transaction failure"));
        assertThat(businessSnapshot()).isEqualTo(before);
        assertThat(service.read(run.id())).isEqualTo(run);
    }
}
