package ma.emsi.cardioview.backend.persistence;

import jakarta.persistence.EntityManager;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.importation.CsvImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.*;

/** Chaque test annule uniquement ses propres fixtures ; aucun nettoyage des données existantes. */
@SpringBootTest
@ActiveProfiles("c3-18")
@EnabledIfSystemProperty(named = "cardioview.c318.integration", matches = "true")
@Transactional
class ExecutionPersistenceTest {
    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry properties) {
        IsolatedPostgres.configure(properties, "cardioview_test_c3_18", 55435);
    }

    @Autowired private EntityManager em;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UtilisateurRepository users;
    @Autowired private SeanceRepository sessions;
    @Autowired private ExecutionRepository executions;
    @Autowired private ConfigurationSimulationRepository configurations;
    @Autowired private ResultatModeleRepository results;
    @Autowired private MesureRepository measurements;
    @Autowired private CsvImportService importer;
    private Utilisateur operator;
    private Seance imported;

    @BeforeEach
    void isolatedFixtures() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("cardioview_test_c3_18");
        assertThat(jdbc.queryForObject("select inet_server_port()", Integer.class)).isEqualTo(5432);
        // Compte technique inactif : cette chaîne n'est pas un mot de passe de connexion.
        operator = users.saveAndFlush(new Utilisateur("Fixture C3-18", "c318-" + UUID.randomUUID(),
                "{disabled}", false));
        var receipt = importer.importCsv(new ByteArrayInputStream("Time [s],HR\n0,94\n1,95\n"
                .getBytes(StandardCharsets.UTF_8)), "fixture.csv", "urn:test:c3-18", operator.getId());
        imported = sessions.findById(receipt.seanceId()).orElseThrow();
    }

    private ConfigurationSimulation config() {
        return configurations.saveAndFlush(new ConfigurationSimulation(120, 2, ScenarioSimulation.STABLE,
                new BigDecimal("75.125"), 42L));
    }

    private Seance simulated() {
        Long id = jdbc.queryForObject("""
                INSERT INTO cardioview.seance(createur_id,source,date_creation)
                VALUES (?, 'SIMULATED', TIMESTAMP '2026-01-01 00:00:00') RETURNING id
                """, Long.class, operator.getId());
        return sessions.findById(id).orElseThrow();
    }

    @Test
    void multipleExecutionsShareMeasurementsAndKeepIndependentState() {
        var first = executions.saveAndFlush(new Execution(imported, operator, null));
        var second = executions.saveAndFlush(new Execution(imported, operator, null));
        jdbc.update("""
                UPDATE cardioview.execution SET etat='PAUSED',position_courante=1,
                    date_debut=TIMESTAMP '2026-01-01 10:00:00' WHERE id=?
                """, first.getId());
        em.clear();
        var savedFirst = executions.findById(first.getId()).orElseThrow();
        var savedSecond = executions.findById(second.getId()).orElseThrow();
        assertThat(savedFirst.getEtat()).isEqualTo(EtatExecution.PAUSED);
        assertThat(savedFirst.getPositionCourante()).isEqualTo(1);
        assertThat(savedFirst.getDateDebut()).isEqualTo(LocalDateTime.of(2026, 1, 1, 10, 0));
        assertThat(savedSecond.getEtat()).isEqualTo(EtatExecution.PREPARED);
        assertThat(savedSecond.getPositionCourante()).isZero();
        assertThat(savedSecond.getDateDebut()).isNull();
        assertThat(savedSecond.getDateFin()).isNull();
        assertThat(savedSecond.getMode()).isEqualTo(SourceType.IMPORTED);
        assertThat(savedFirst.getSeance().getId()).isEqualTo(savedSecond.getSeance().getId());
        assertThat(savedFirst.getOperateur().getId()).isEqualTo(operator.getId());
        assertThat(savedSecond.getConfigurationSimulation()).isNull();
        assertThat(measurements.countBySeanceId(imported.getId())).isEqualTo(2);
        assertThat(sessions.findById(imported.getId()).orElseThrow().getCsvContent())
                .isEqualTo("Time [s],HR\n0,94\n1,95\n".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void simulatedConfigurationRoundTripsWithExactNumericAndSeed() {
        var config = config();
        var run = executions.saveAndFlush(new Execution(simulated(), operator, config));
        em.clear();
        var restored = executions.findById(run.getId()).orElseThrow();
        var parameters = restored.getConfigurationSimulation();
        assertThat(restored.getMode()).isEqualTo(SourceType.SIMULATED);
        assertThat(parameters.getDureeSecondes()).isEqualTo(120);
        assertThat(parameters.getIntervalleSecondes()).isEqualTo(2);
        assertThat(parameters.getScenario()).isEqualTo(ScenarioSimulation.STABLE);
        assertThat(parameters.getBpmInitial()).isEqualByComparingTo("75.125");
        assertThat(parameters.getGraine()).isEqualTo(42L);
    }

    @Test
    void optionalSeedAndUnavailableOutputsArePersistable() {
        var config = configurations.saveAndFlush(new ConfigurationSimulation(1, 1, ScenarioSimulation.HAUSSE,
                BigDecimal.ONE, null));
        var run = executions.saveAndFlush(new Execution(simulated(), operator, config));
        var result = results.saveAndFlush(new ResultatModele(run, TypeModele.ARIMA, null,
                LocalDateTime.of(2026, 1, 1, 12, 0), 30, null, null, "TEST_INDISPONIBLE"));
        em.clear();
        assertThat(configurations.findById(config.getId()).orElseThrow().getGraine()).isNull();
        var restored = results.findById(result.getId()).orElseThrow();
        assertThat(restored.getVersion()).isNull();
        assertThat(restored.getValeurPredite()).isNull();
        assertThat(restored.getClassePredite()).isNull();
        assertThat(restored.getStatut()).isEqualTo("TEST_INDISPONIBLE");
    }

    @Test
    void syntheticModelResponsesRetainTraceabilityWithoutRunningModels() {
        var run = executions.saveAndFlush(new Execution(imported, operator, null));
        var instant = LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123456000);
        // Fixtures de stockage uniquement : aucune prédiction calculée ou présentée comme résultat réel.
        var arima = results.saveAndFlush(new ResultatModele(run, TypeModele.ARIMA, "fixture-v1",
                instant, 30, new BigDecimal("83.123456789"), null, "TEST_FIXTURE"));
        var xgb = results.saveAndFlush(new ResultatModele(run, TypeModele.XGBOOST, "fixture-v2",
                instant, 60, null, "STABLE", "TEST_FIXTURE"));
        em.clear();
        var restored = results.findById(arima.getId()).orElseThrow();
        assertThat(restored.getExecution().getId()).isEqualTo(run.getId());
        assertThat(restored.getModele()).isEqualTo(TypeModele.ARIMA);
        assertThat(restored.getVersion()).isEqualTo("fixture-v1");
        assertThat(restored.getInstantReference()).isEqualTo(instant);
        assertThat(restored.getHorizonSecondes()).isEqualTo(30);
        assertThat(restored.getValeurPredite()).isEqualByComparingTo("83.123456789");
        assertThat(restored.getClassePredite()).isNull();
        var classification = results.findById(xgb.getId()).orElseThrow();
        assertThat(classification.getModele()).isEqualTo(TypeModele.XGBOOST);
        assertThat(classification.getValeurPredite()).isNull();
        assertThat(classification.getClassePredite()).isEqualTo("STABLE");
    }

    @Test
    void oneConfigurationCannotBeSharedByTwoExecutions() {
        var parameters = config();
        var session = simulated();
        executions.saveAndFlush(new Execution(session, operator, parameters));
        assertThatThrownBy(() -> executions.saveAndFlush(new Execution(session, operator, parameters)))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_execution_configuration");
    }

    @Test
    void constructorsRejectConfigurationOnImportedAndMissingConfigurationOnSimulated() {
        assertThatThrownBy(() -> new Execution(imported, operator, config())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Execution(simulated(), operator, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void repeatedImportStillReusesSessionAfterV4() {
        long count = measurements.count();
        var receipt = importer.importCsv(new ByteArrayInputStream("Time [s],HR\n0,94\n1,95\n"
                .getBytes(StandardCharsets.UTF_8)), "renamed.csv", "urn:test:c3-18", operator.getId());
        assertThat(receipt.status().name()).isEqualTo("ALREADY_IMPORTED");
        assertThat(receipt.seanceId()).isEqualTo(imported.getId());
        assertThat(measurements.count()).isEqualTo(count);
    }

    static Stream<Arguments> invalidSql() {
        return Stream.of(
                Arguments.of("configuration_simulation", "duree_secondes=0", "ck_configuration_duree"),
                Arguments.of("configuration_simulation", "intervalle_secondes=-1", "ck_configuration_intervalle"),
                Arguments.of("configuration_simulation", "scenario='INCONNU'", "ck_configuration_scenario"),
                Arguments.of("configuration_simulation", "bpm_initial=0", "ck_configuration_bpm"),
                Arguments.of("configuration_simulation", "bpm_initial='NaN'::numeric", "ck_configuration_bpm"),
                Arguments.of("configuration_simulation", "bpm_initial='Infinity'::numeric", "ck_configuration_bpm"),
                Arguments.of("execution", "position_courante=-1", "ck_execution_position"),
                Arguments.of("execution", "etat='INCONNU'", "ck_execution_etat"),
                Arguments.of("execution", "date_debut='2026-01-02',date_fin='2026-01-01'", "ck_execution_dates"),
                Arguments.of("execution", "mode='IMPORTED'", "ck_execution_configuration"),
                Arguments.of("execution", "configuration_simulation_id=NULL", "ck_execution_configuration"),
                Arguments.of("execution", "operateur_id=-1", "fk_execution_operateur"),
                Arguments.of("execution", "seance_id=-1", "fk_execution_seance_mode"),
                Arguments.of("resultat_modele", "execution_id=-1", "fk_resultat_execution"),
                Arguments.of("resultat_modele", "modele='LSTM'", "ck_resultat_modele"),
                Arguments.of("resultat_modele", "horizon_secondes=0", "ck_resultat_horizon"),
                Arguments.of("resultat_modele", "valeur_predite='NaN'::numeric", "ck_resultat_valeur"),
                Arguments.of("resultat_modele", "valeur_predite='Infinity'::numeric", "ck_resultat_valeur"),
                Arguments.of("resultat_modele", "statut=' '", "ck_resultat_statut"),
                Arguments.of("resultat_modele", "version=' '", "ck_resultat_version"),
                Arguments.of("resultat_modele", "classe_predite='STABLE'", "ck_resultat_sortie"),
                Arguments.of("resultat_modele", "modele='XGBOOST'", "ck_resultat_sortie")
        );
    }

    @ParameterizedTest(name = "{0}: {2}")
    @MethodSource("invalidSql")
    void sqlRejectsInvalidValuesEvenWhenBypassingJpa(String table, String assignment, String constraint) {
        var config = config();
        var run = executions.saveAndFlush(new Execution(simulated(), operator, config));
        var result = results.saveAndFlush(new ResultatModele(run, TypeModele.ARIMA, "fixture-v1",
                LocalDateTime.of(2026, 1, 1, 12, 0), 30, BigDecimal.TEN, null, "TEST_FIXTURE"));
        long id = switch (table) {
            case "configuration_simulation" -> config.getId();
            case "execution" -> run.getId();
            default -> result.getId();
        };
        assertThatThrownBy(() -> jdbc.update("UPDATE cardioview." + table + " SET " + assignment + " WHERE id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining(constraint);
    }

    @Test
    void sqlRejectsModeDifferentFromSessionSource() {
        var run = executions.saveAndFlush(new Execution(simulated(), operator, config()));
        assertThatThrownBy(() -> jdbc.update("UPDATE cardioview.execution SET seance_id=? WHERE id=?",
                imported.getId(), run.getId()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_execution_seance_mode");
    }
}
