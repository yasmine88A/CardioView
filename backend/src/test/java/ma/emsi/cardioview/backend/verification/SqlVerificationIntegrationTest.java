package ma.emsi.cardioview.backend.verification;

import com.fasterxml.jackson.databind.*;
import ma.emsi.cardioview.backend.auth.*;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.execution.*;
import ma.emsi.cardioview.backend.importation.CsvImportReceipt;
import ma.emsi.cardioview.backend.persistence.*;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

/** Scénario SQL sur une base neuve, avec commits réels via les services C3-19. */
@SpringBootTest
@ActiveProfiles("c3-20")
@EnabledIfSystemProperty(named = "cardioview.c320.integration", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SqlVerificationIntegrationTest {
    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        IsolatedPostgres.configure(properties, "cardioview_test_c3_20", 55438);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired AuthorizedImportService importer;
    @Autowired ExecutionService executions;
    @Autowired UtilisateurRepository users;
    @Autowired RoleRepository roles;
    @Autowired PlatformTransactionManager transactions;
    private Utilisateur operator;
    private byte[] originalCsv;
    private CsvImportReceipt imported;
    private ExecutionView simulated;
    private ExecutionView first;
    private ExecutionView second;
    private final List<Map<String, String>> constraintResults = new ArrayList<>();

    private Path workspace() {
        Path path = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        return path.endsWith("backend") ? path.getParent() : path;
    }

    @BeforeAll
    void createOnlyIsolatedFixture() throws Exception {
        assertThat(jdbc.queryForObject("select current_database()", String.class))
                .isEqualTo("cardioview_test_c3_20");
        assertThat(jdbc.queryForObject("select count(*) from cardioview.seance", Long.class)).isZero();
        var role = roles.findByCode(Role.OPERATEUR_SUIVI).orElseThrow();
        operator = users.saveAndFlush(new Utilisateur("Fixture SQL C3-20", "c320-" + UUID.randomUUID(),
                "{disabled}", true, Set.of(role)));
        originalCsv = Files.readAllBytes(workspace().resolve("tests/fixtures/csv/c3-06-mixed.csv"));
    }

    @BeforeEach
    void authenticateFixture() {
        var principal = new CardioUser(operator);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    private Map<String, String> fingerprint() {
        var result = new TreeMap<String, String>();
        for (String table : List.of("utilisateur", "role", "utilisateur_role", "seance", "mesure",
                "execution", "configuration_simulation", "resultat_modele")) {
            result.put(table, jdbc.queryForObject("SELECT md5(coalesce(string_agg(row_data,E'\\n' ORDER BY row_data),'')) "
                    + "FROM (SELECT to_jsonb(t)::text row_data FROM cardioview." + table + " t) snapshot", String.class));
        }
        return result;
    }

    @Test @Order(1)
    void importCommitsOriginalCsvAndCoherentReportVerifiedBySql() throws Exception {
        imported = importer.importCsv(new ByteArrayInputStream(originalCsv),
                "c3-06-mixed.csv", "urn:test:c3-20:controlled-fixture");
        assertThat(imported.status()).isEqualTo(CsvImportReceipt.Status.IMPORTED);
        assertThat(imported.rowsInserted()).isEqualTo(4);
        var session = jdbc.queryForMap("""
                SELECT nb_lignes_lues,nb_mesures,nb_lignes_rejetees,csv_content,
                       encode(sha256(csv_content),'hex') archive_hash, csv_sha256, bilan_import::text
                FROM cardioview.seance WHERE id=?
                """, imported.seanceId());
        assertThat(session).containsEntry("nb_lignes_lues", 7L).containsEntry("nb_mesures", 4L)
                .containsEntry("nb_lignes_rejetees", 3L).containsEntry("csv_sha256", imported.sha256())
                .containsEntry("archive_hash", imported.sha256());
        assertThat((byte[]) session.get("csv_content")).isEqualTo(originalCsv);
        assertThat(json.readTree((String) session.get("bilan_import")))
                .isEqualTo(json.readTree(json.writeValueAsString(imported.validation())));
        assertThat(jdbc.queryForList("SELECT index_mesure FROM cardioview.mesure WHERE seance_id=? ORDER BY index_mesure",
                Integer.class, imported.seanceId())).containsExactly(0, 3, 5, 6);
        assertThat(jdbc.queryForList("SELECT bpm::text FROM cardioview.mesure WHERE seance_id=? ORDER BY index_mesure",
                String.class, imported.seanceId())).containsExactly("94", "95", "96", "97");
    }

    @Test @Order(2)
    void simulatedConfigurationAndPreparedExecutionAreJoinedInSql() {
        var parameters = new SimulationParameters(120, 2, ScenarioSimulation.STABLE, new BigDecimal("75.125"), 42L);
        simulated = executions.prepareSimulation(parameters);
        assertThat(simulated.configuration()).isEqualTo(parameters);
        var row = jdbc.queryForMap("""
                SELECT s.source,s.createur_id,e.operateur_id,e.etat,e.position_courante,e.date_debut,e.date_fin,
                       c.duree_secondes,c.intervalle_secondes,c.scenario,c.bpm_initial,c.graine
                FROM cardioview.execution e JOIN cardioview.seance s ON s.id=e.seance_id
                JOIN cardioview.configuration_simulation c ON c.id=e.configuration_simulation_id WHERE e.id=?
                """, simulated.id());
        assertThat(row).containsEntry("source", "SIMULATED").containsEntry("createur_id", operator.getId())
                .containsEntry("operateur_id", operator.getId()).containsEntry("etat", "PREPARED")
                .containsEntry("position_courante", 0).containsEntry("date_debut", null).containsEntry("date_fin", null)
                .containsEntry("duree_secondes", 120).containsEntry("intervalle_secondes", 2)
                .containsEntry("scenario", "STABLE").containsEntry("graine", 42L);
        assertThat((BigDecimal) row.get("bpm_initial")).isEqualByComparingTo("75.125");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cardioview.mesure WHERE seance_id=?",
                Long.class, simulated.seanceId())).isZero();
    }

    @Test @Order(3)
    void twoPreparedExecutionsReuseSessionAndDoNotCopyOriginalMeasurements() {
        var beforeSession = jdbc.queryForObject("SELECT to_jsonb(s)::text FROM cardioview.seance s WHERE id=?",
                String.class, imported.seanceId());
        var beforeRows = jdbc.queryForList("SELECT to_jsonb(m)::text FROM cardioview.mesure m WHERE seance_id=? ORDER BY index_mesure",
                String.class, imported.seanceId());
        first = executions.prepareImportedExecution(imported.seanceId());
        second = executions.prepareImportedExecution(imported.seanceId());
        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(first.seanceId()).isEqualTo(second.seanceId()).isEqualTo(imported.seanceId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cardioview.execution WHERE seance_id=?", Long.class,
                imported.seanceId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT to_jsonb(s)::text FROM cardioview.seance s WHERE id=?",
                String.class, imported.seanceId())).isEqualTo(beforeSession);
        assertThat(jdbc.queryForList("SELECT to_jsonb(m)::text FROM cardioview.mesure m WHERE seance_id=? ORDER BY index_mesure",
                String.class, imported.seanceId())).isEqualTo(beforeRows);
    }

    @Test @Order(4)
    void suppliedStoppedSnapshotPersistsWithoutPretendingToStopARealEngine() {
        var beforeRows = jdbc.queryForList("SELECT to_jsonb(m)::text FROM cardioview.mesure m WHERE seance_id=? ORDER BY index_mesure",
                String.class, imported.seanceId());
        var start = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        first = executions.saveState(first.id(), first.etat(), new ExecutionSnapshot(EtatExecution.RUNNING, 0, start, null));
        first = executions.saveState(first.id(), first.etat(), new ExecutionSnapshot(EtatExecution.RUNNING, 3, start, null));
        first = executions.saveState(first.id(), first.etat(), new ExecutionSnapshot(EtatExecution.PAUSED, 3, start, null));
        first = executions.saveState(first.id(), first.etat(), new ExecutionSnapshot(EtatExecution.RUNNING, 3, start, null));
        first = executions.saveState(first.id(), first.etat(), new ExecutionSnapshot(EtatExecution.STOPPED, 3, start, start.plusSeconds(4)));
        var row = jdbc.queryForMap("SELECT etat,position_courante,date_debut,date_fin FROM cardioview.execution WHERE id=?", first.id());
        assertThat(row).containsEntry("etat", "STOPPED").containsEntry("position_courante", 3);
        assertThat(jdbc.queryForObject("SELECT date_fin>=date_debut FROM cardioview.execution WHERE id=?",
                Boolean.class, first.id())).isTrue();
        assertThat(executions.read(second.id()).etat().etat()).isEqualTo(EtatExecution.PREPARED);
        assertThat(jdbc.queryForList("SELECT to_jsonb(m)::text FROM cardioview.mesure m WHERE seance_id=? ORDER BY index_mesure",
                String.class, imported.seanceId())).isEqualTo(beforeRows);
    }

    @Test @Order(5)
    void reimportAndBlockingCsvCannotDuplicateOrAlterExistingBusinessRows() {
        var before = fingerprint();
        var again = importer.importCsv(new ByteArrayInputStream(originalCsv), "renamed.csv", "urn:test:c3-20:retry");
        assertThat(again.status()).isEqualTo(CsvImportReceipt.Status.ALREADY_IMPORTED);
        assertThat(again.seanceId()).isEqualTo(imported.seanceId());
        assertThat(again.rowsInserted()).isZero();
        byte[] bad = "Time [s],PULSE\n0,94\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var rejected = importer.importCsv(new ByteArrayInputStream(bad), "blocked.csv", "urn:test:c3-20:blocked");
        assertThat(rejected.status()).isEqualTo(CsvImportReceipt.Status.REJECTED);
        assertThat(fingerprint()).isEqualTo(before);
    }

    static Stream<Arguments> rejectedWrites() {
        return Stream.of(
                Arguments.of("duplicateIndex", "23505", "uk_mesure_seance_index"),
                Arguments.of("duplicateTime", "23505", "uk_mesure_seance_temps"),
                Arguments.of("duplicateImport", "23505", "uk_seance_createur_csv"),
                Arguments.of("foreignMeasure", "23503", "fk_mesure_seance"),
                Arguments.of("foreignOperator", "23503", "fk_execution_operateur"),
                Arguments.of("mismatchedSource", "23503", "fk_execution_seance_mode"),
                Arguments.of("sharedConfiguration", "23505", "uk_execution_configuration"),
                Arguments.of("missingConfiguration", "23514", "ck_execution_configuration"),
                Arguments.of("invalidState", "23514", "ck_execution_etat"),
                Arguments.of("negativePosition", "23514", "ck_execution_position"),
                Arguments.of("invalidDuration", "23514", "ck_configuration_duree"),
                Arguments.of("reversedDates", "23514", "ck_execution_dates"),
                Arguments.of("invalidCounters", "23514", "ck_seance_import"),
                Arguments.of("blockingReport", "23514", "ck_seance_import"),
                Arguments.of("invalidHr", "23514", "ck_mesure_bpm")
        );
    }

    @ParameterizedTest(name = "{0}: {2}") @MethodSource("rejectedWrites") @Order(6)
    void databaseRejectsInconsistentWritesAndRollsBackOnlyTheAttempt(String test, String state, String constraint) {
        var before = fingerprint();
        String sql = switch (test) {
            case "duplicateIndex" -> "INSERT INTO cardioview.mesure(seance_id,index_mesure,elapsed_seconds,bpm,qualite,csv_line_number) VALUES ("+imported.seanceId()+",0,999,94,'VALIDATED',1000)";
            case "duplicateTime" -> "INSERT INTO cardioview.mesure(seance_id,index_mesure,elapsed_seconds,bpm,qualite,csv_line_number) VALUES ("+imported.seanceId()+",999,0,94,'VALIDATED',1000)";
            case "foreignMeasure" -> "INSERT INTO cardioview.mesure(seance_id,index_mesure,elapsed_seconds,bpm,qualite,csv_line_number) VALUES (-1,0,0,94,'VALIDATED',2)";
            case "duplicateImport" -> """
                    INSERT INTO cardioview.seance(createur_id,source,date_creation,nom_fichier,reference_source,
                        csv_sha256,csv_content,bilan_import,nb_lignes_lues,nb_lignes_rejetees,nb_mesures)
                    SELECT createur_id,source,date_creation,nom_fichier,reference_source,csv_sha256,
                        csv_content,bilan_import,nb_lignes_lues,nb_lignes_rejetees,nb_mesures
                    FROM cardioview.seance WHERE id=
                    """ + imported.seanceId();
            case "sharedConfiguration" -> """
                    INSERT INTO cardioview.execution(seance_id,operateur_id,mode,configuration_simulation_id,etat,position_courante)
                    SELECT seance_id,operateur_id,mode,configuration_simulation_id,'PREPARED',0
                    FROM cardioview.execution WHERE id=
                    """ + simulated.id();
            case "foreignOperator" -> "UPDATE cardioview.execution SET operateur_id=-1 WHERE id="+first.id();
            case "mismatchedSource" -> "UPDATE cardioview.execution SET seance_id="+simulated.seanceId()+" WHERE id="+first.id();
            case "missingConfiguration" -> "UPDATE cardioview.execution SET configuration_simulation_id=NULL WHERE id="+simulated.id();
            case "invalidState" -> "UPDATE cardioview.execution SET etat='UNKNOWN' WHERE id="+first.id();
            case "negativePosition" -> "UPDATE cardioview.execution SET position_courante=-1 WHERE id="+first.id();
            case "invalidDuration" -> "UPDATE cardioview.configuration_simulation SET duree_secondes=0 WHERE id=(SELECT configuration_simulation_id FROM cardioview.execution WHERE id="+simulated.id()+")";
            case "reversedDates" -> "UPDATE cardioview.execution SET date_fin=date_debut-interval '1 second' WHERE id="+first.id();
            case "invalidCounters" -> "UPDATE cardioview.seance SET nb_mesures=999 WHERE id="+imported.seanceId();
            case "blockingReport" -> "UPDATE cardioview.seance SET bilan_import=jsonb_set(bilan_import,'{canProceed}','false'::jsonb) WHERE id="+imported.seanceId();
            default -> "UPDATE cardioview.mesure SET bpm=0 WHERE seance_id="+imported.seanceId()+" AND index_mesure=0";
        };
        var tx = new TransactionTemplate(transactions);
        Throwable error = catchThrowable(() -> tx.executeWithoutResult(status -> jdbc.execute(sql)));
        assertThat(error).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
        Throwable cause = error;
        while (cause.getCause() != null) { cause = cause.getCause(); }
        assertThat(cause).isInstanceOf(SQLException.class);
        assertThat(((SQLException) cause).getSQLState()).isEqualTo(state);
        assertThat(fingerprint()).isEqualTo(before);
        constraintResults.add(Map.of("case", test, "sqlState", state, "constraint", constraint, "result", "REJECTED_AND_ROLLED_BACK"));
    }

    @Test @Order(7)
    void readOnlySqlReportConfirmsMigrationsRelationsCountsAndAvailableStates() throws Exception {
        var tx = new TransactionTemplate(transactions);
        tx.setReadOnly(true);
        String query = Files.readString(workspace().resolve("database/verify-c3-20.sql"));
        String raw = tx.execute(status -> jdbc.queryForObject(query, String.class));
        JsonNode report = json.readTree(raw);
        assertThat(report.path("database").asText()).isEqualTo("cardioview_test_c3_20");
        assertThat(report.path("migrations").findValuesAsText("version")).containsExactly("1", "2", "3", "4", "5");
        for (JsonNode migration : report.path("migrations")) { assertThat(migration.path("success").asBoolean()).isTrue(); }
        assertThat(report.path("counts").path("sessions").asInt()).isEqualTo(2);
        assertThat(report.path("counts").path("measurements").asInt()).isEqualTo(4);
        assertThat(report.path("counts").path("executions").asInt()).isEqualTo(3);
        assertThat(report.path("counts").path("configurations").asInt()).isEqualTo(1);
        report.path("integrity").fields().forEachRemaining(entry ->
                assertThat(entry.getValue().asLong()).as(entry.getKey()).isZero());
        var importedSql = report.path("imports").get(0);
        assertThat(importedSql.path("archiveSha256Matches").asBoolean()).isTrue();
        assertThat(importedSql.path("rowsRead").asInt()).isEqualTo(7);
        assertThat(importedSql.path("rowsAccepted").asInt()).isEqualTo(4);
        assertThat(importedSql.path("rowsRejected").asInt()).isEqualTo(3);
        assertThat(importedSql.path("reportRejectionDetails").asInt()).isEqualTo(3);
        assertThat(importedSql.path("executions").asInt()).isEqualTo(2);
        for (JsonNode constraint : report.path("validatedConstraints")) {
            assertThat(constraint.path("validated").asBoolean()).isTrue();
        }
        assertThat(constraintResults).hasSize(15);
        String evidence = System.getProperty("cardioview.c320.evidence");
        if (evidence != null) {
            Path output = Path.of(evidence).toAbsolutePath().normalize();
            if (!output.startsWith(workspace().resolve("tmp/c3-20"))) {
                throw new IllegalArgumentException("Destination de preuve hors tmp/c3-20.");
            }
            Files.createDirectories(output);
            json.writerWithDefaultPrettyPrinter().writeValue(output.resolve("junit-sql.json").toFile(), report);
            json.writerWithDefaultPrettyPrinter().writeValue(output.resolve("constraint-rejections.json").toFile(), constraintResults);
        }
    }
}
