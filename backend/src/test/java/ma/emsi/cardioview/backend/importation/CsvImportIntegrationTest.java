package ma.emsi.cardioview.backend.importation;

import ma.emsi.cardioview.backend.csv.CsvValidationService;
import ma.emsi.cardioview.backend.domain.Utilisateur;
import ma.emsi.cardioview.backend.persistence.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Pas de @Transactional sur le test : vérifie les commits/rollbacks réels du service. */
@SpringBootTest
@ActiveProfiles("integration")
@EnabledIfSystemProperty(named = "cardioview.integration", matches = "true")
class CsvImportIntegrationTest {
    @Autowired private CsvImportService importer;
    @Autowired private CsvValidationService validator;
    @Autowired private SeanceRepository sessions;
    @Autowired private MesureRepository measurements;
    @Autowired private UtilisateurRepository users;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clearOnlyDedicatedEphemeralDatabase() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("cardioview_test_c3_07");
        jdbc.execute("DROP TRIGGER IF EXISTS force_import_failure ON cardioview.mesure");
        jdbc.execute("DROP FUNCTION IF EXISTS cardioview.force_import_failure()");
        jdbc.execute("TRUNCATE cardioview.mesure, cardioview.seance, cardioview.utilisateur CASCADE");
        // Ne pas réinitialiser les séquences : Hibernate conserve des blocs d'identifiants alloués.
    }

    private CsvImportReceipt local(String csv) {
        return importer.importLocalCsv(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "test.csv", "urn:test:constructed");
    }

    private void assertEmpty() {
        assertThat(sessions.count()).isZero();
        assertThat(measurements.count()).isZero();
        assertThat(users.count()).isZero();
    }

    @Test
    @EnabledIfSystemProperty(named = "cardioview.csv", matches = ".+")
    void commitsAllRealRowsWithExactValuesAndProvenance() throws Exception {
        byte[] original = Files.readAllBytes(Path.of(System.getProperty("cardioview.csv")));
        var expected = validator.validate(new ByteArrayInputStream(original));
        var receipt = importer.importLocalCsv(new ByteArrayInputStream(original), "bidmc_01_Numerics.csv",
                "https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv");
        assertThat(receipt.status()).isEqualTo(CsvImportReceipt.Status.IMPORTED);
        assertThat(receipt.rowsInserted()).isEqualTo(481);
        var saved = sessions.findById(receipt.seanceId()).orElseThrow();
        assertThat(saved.estImportee()).isTrue();
        assertThat(saved.getCsvContent()).isEqualTo(original);
        assertThat(saved.getCsvSha256()).isEqualTo("27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5");
        assertThat(saved.getBilanImport()).isEqualTo(expected.report());
        assertThat(saved.getNomFichier()).isEqualTo("bidmc_01_Numerics.csv");
        assertThat(saved.getReferenceSource()).startsWith("https://physionet.org/");
        assertThat(saved.getDateCreation()).isNotNull();
        var rows = measurements.findBySeanceIdOrderByIndexMesure(receipt.seanceId());
        assertThat(rows).hasSize(481);
        for (int index = 0; index < rows.size(); index++) {
            assertThat(rows.get(index).getIndexMesure()).isEqualTo(index);
            assertThat(rows.get(index).getElapsedSeconds()).isEqualByComparingTo(expected.acceptedRows().get(index).elapsedSeconds());
            assertThat(rows.get(index).getBpm()).isEqualByComparingTo(expected.acceptedRows().get(index).bpm());
            assertThat(rows.get(index).getCsvLineNumber()).isEqualTo(expected.acceptedRows().get(index).line());
            assertThat(rows.get(index).getQualite()).isEqualTo("VALIDATED");
        }
        assertThat(users.findById(receipt.createurId()).orElseThrow().isActif()).isFalse();
    }

    @Test
    void preservesRejectionsAndSourceIndicesInsteadOfRenumbering() {
        var receipt = local("Time [s],HR\n0,94\n1,\n2,abc\n3,95\n3,96\n4,96\n6,97\n");
        assertThat(receipt.rowsInserted()).isEqualTo(4);
        assertThat(receipt.validation().rowsRejected()).isEqualTo(3);
        assertThat(measurements.findBySeanceIdOrderByIndexMesure(receipt.seanceId()))
                .extracting(row -> row.getIndexMesure()).containsExactly(0, 3, 5, 6);
        assertThat(sessions.findById(receipt.seanceId()).orElseThrow().getBilanImport().rejectedRows()).hasSize(3);
    }

    @Test
    void blockingFilesCreateNeitherSessionNorIdentity() {
        for (String csv : List.of("Time [s],PULSE\n0,94\n", "Time [s],HR\n2,94\n1,95\n")) {
            assertThat(local(csv).status()).isEqualTo(CsvImportReceipt.Status.REJECTED);
            assertEmpty();
        }
    }

    @Test
    void rowDuplicatesAreNotPersisted() {
        var receipt = local("Time [s],HR\n0,94\n0,95\n1,96\n");
        assertThat(receipt.rowsInserted()).isEqualTo(2);
        assertThat(receipt.validation().rowsRejected()).isEqualTo(1);
        assertThat(measurements.findBySeanceIdOrderByIndexMesure(receipt.seanceId()))
                .extracting(row -> row.getIndexMesure()).containsExactly(0, 2);
    }

    @Test
    void repeatedFileReusesSameSessionWithoutChangingOriginalMetadata() {
        String csv = "Time [s],HR\n0,94\n1,95\n";
        var first = local(csv);
        var second = importer.importLocalCsv(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "renamed.csv", "changed reference");
        assertThat(second.status()).isEqualTo(CsvImportReceipt.Status.ALREADY_IMPORTED);
        assertThat(second.seanceId()).isEqualTo(first.seanceId());
        assertThat(second.rowsInserted()).isZero();
        assertThat(sessions.count()).isEqualTo(1);
        assertThat(measurements.count()).isEqualTo(2);
        assertThat(sessions.findById(first.seanceId()).orElseThrow().getNomFichier()).isEqualTo("test.csv");
    }

    @Test
    void concurrentIdenticalImportsCreateOnlyOneSession() throws Exception {
        var executor = Executors.newFixedThreadPool(4);
        var ready = new CountDownLatch(4);
        var start = new CountDownLatch(1);
        List<Future<CsvImportReceipt>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < 4; index++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) { throw new IllegalStateException("Test synchronization timeout"); }
                    return local("Time [s],HR\n0,94\n1,94\n2,94\n");
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<CsvImportReceipt> receipts = new ArrayList<>();
            for (var future : futures) { receipts.add(future.get(30, TimeUnit.SECONDS)); }
            assertThat(receipts.stream().filter(r -> r.status() == CsvImportReceipt.Status.IMPORTED).count()).isEqualTo(1);
            assertThat(receipts.stream().filter(r -> r.status() == CsvImportReceipt.Status.ALREADY_IMPORTED).count()).isEqualTo(3);
            assertThat(receipts.stream().map(CsvImportReceipt::seanceId).distinct().count()).isEqualTo(1);
            assertThat(sessions.count()).isEqualTo(1);
            assertThat(measurements.count()).isEqualTo(3);
            assertThat(users.count()).isEqualTo(1);
        } finally { start.countDown(); executor.shutdownNow(); }
    }

    @Test
    void sqlFailureAfterFirstInsertRollsBackEverything() {
        failAtMeasurement(1);
        try {
            assertThatThrownBy(() -> local("Time [s],HR\n0,94\n1,95\n2,96\n"))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("Forced failure at measurement index 1");
            assertEmpty();
        } finally {
            jdbc.execute("DROP TRIGGER force_import_failure ON cardioview.mesure");
            jdbc.execute("DROP FUNCTION cardioview.force_import_failure()");
        }
    }

    /** C3-09 : le rollback doit aussi fonctionner au-dela du premier batch Hibernate de 50. */
    @Test
    void lateSqlFailurePreservesPreviouslyCommittedImportAndAccount() {
        var previous = local("Time [s],HR\n0,88\n1,89\n");
        var before = storedBusinessRows();
        StringBuilder csv = new StringBuilder("Time [s],HR\n");
        for (int index = 0; index < 100; index++) csv.append(index).append(",94\n");
        failAtMeasurement(74);
        try {
            assertThatThrownBy(() -> local(csv.toString()))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("Forced failure at measurement index 74");
            assertThat(sessions.count()).isEqualTo(1);
            assertThat(measurements.count()).isEqualTo(2);
            assertThat(users.count()).isEqualTo(1);
            assertThat(sessions.existsById(previous.seanceId())).isTrue();
            assertThat(storedBusinessRows()).isEqualTo(before);
        } finally {
            jdbc.execute("DROP TRIGGER force_import_failure ON cardioview.mesure");
            jdbc.execute("DROP FUNCTION cardioview.force_import_failure()");
        }
    }

    private List<String> storedBusinessRows() {
        // Comparaison SQL, sans relire le cache JPA ni exposer de hash de mot de passe.
        return jdbc.queryForList("""
                SELECT 'seance:' || to_jsonb(s)::text AS snapshot FROM cardioview.seance s
                UNION ALL SELECT 'mesure:' || to_jsonb(m)::text FROM cardioview.mesure m
                UNION ALL SELECT 'utilisateur:' || (to_jsonb(u) - 'password_hash')::text FROM cardioview.utilisateur u
                ORDER BY snapshot
                """, String.class);
    }

    private void failAtMeasurement(int index) {
        jdbc.execute("""
                CREATE FUNCTION cardioview.force_import_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.index_mesure = %d THEN
                    IF (SELECT count(*) FROM cardioview.mesure WHERE seance_id=NEW.seance_id) <> %d THEN
                      RAISE EXCEPTION 'Expected persisted prefix not observed';
                    END IF;
                    RAISE EXCEPTION 'Forced failure at measurement index %%', NEW.index_mesure;
                  END IF;
                  RETURN NEW;
                END $$
                """.formatted(index, index));
        jdbc.execute("CREATE TRIGGER force_import_failure BEFORE INSERT ON cardioview.mesure FOR EACH ROW EXECUTE FUNCTION cardioview.force_import_failure()");
    }

    @Test
    void unknownCreatorCannotCreateASession() {
        assertThatThrownBy(() -> importer.importCsv(new ByteArrayInputStream("Time [s],HR\n0,94\n".getBytes(StandardCharsets.UTF_8)),
                "test.csv", null, Long.MAX_VALUE)).isInstanceOf(IllegalArgumentException.class);
        assertEmpty();
    }

    private void insert(Long session, int index, BigDecimal time, BigDecimal bpm) {
        jdbc.update("INSERT INTO cardioview.mesure(seance_id,index_mesure,elapsed_seconds,bpm,qualite,csv_line_number) VALUES (?,?,?,?,?,?)",
                session, index, time, bpm, "VALIDATED", 100L);
    }

    @Test
    void databaseEnforcesIndexUniqueness() {
        var receipt = local("Time [s],HR\n0,94\n1,95\n");
        assertThatThrownBy(() -> insert(receipt.seanceId(), 0, new BigDecimal("99"), new BigDecimal("94")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_mesure_seance_index");
        assertThat(measurements.count()).isEqualTo(2);
    }

    @Test
    void databaseEnforcesTimestampUniquenessIndependentlyOfIndex() {
        var receipt = local("Time [s],HR\n0,94\n1,95\n");
        assertThatThrownBy(() -> insert(receipt.seanceId(), 99, new BigDecimal("0.00"), new BigDecimal("94")))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_mesure_seance_temps");
        assertThat(measurements.count()).isEqualTo(2);
    }

    @Test
    void databaseEnforcesForeignKeyAndValueConstraints() {
        var receipt = local("Time [s],HR\n0,94\n");
        assertThatThrownBy(() -> insert(Long.MAX_VALUE, 9, BigDecimal.TEN, BigDecimal.TEN))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_mesure_seance");
        assertThatThrownBy(() -> insert(receipt.seanceId(), -1, BigDecimal.TEN, BigDecimal.TEN))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_mesure_index");
        assertThatThrownBy(() -> insert(receipt.seanceId(), 9, BigDecimal.TEN, BigDecimal.ZERO))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_mesure_bpm");
        assertThat(measurements.count()).isEqualTo(1);
    }

    @Test
    void sameFileCanBelongToTwoDistinctCreators() {
        for (String login : List.of("creator-1", "creator-2")) {
            var user = users.saveAndFlush(new Utilisateur(login, login,
                    new BCryptPasswordEncoder().encode(UUID.randomUUID().toString()), false));
            var receipt = importer.importCsv(new ByteArrayInputStream("Time [s],HR\n0,94\n".getBytes(StandardCharsets.UTF_8)),
                    "test.csv", null, user.getId());
            assertThat(receipt.status()).isEqualTo(CsvImportReceipt.Status.IMPORTED);
        }
        assertThat(sessions.count()).isEqualTo(2);
        assertThat(measurements.count()).isEqualTo(2);
    }

    @Test
    void numericColumnsPreserveDecimalPrecisionBeyondDouble() {
        var receipt = local("Time [s],HR\n0.1234567890123456789,94.1234567890123456789\n1.1234567890123456789,95.9876543210987654321\n");
        var rows = measurements.findBySeanceIdOrderByIndexMesure(receipt.seanceId());
        assertThat(rows.getFirst().getElapsedSeconds()).isEqualByComparingTo("0.1234567890123456789");
        assertThat(rows.getFirst().getBpm()).isEqualByComparingTo("94.1234567890123456789");
        assertThat(rows.getLast().getBpm()).isEqualByComparingTo("95.9876543210987654321");
    }

    @Test
    void csvLogicalIndexIsDistinctFromPhysicalLineWithMultilineFields() {
        var receipt = local("Time [s],HR,note\n0,94,\"first\ncontinued\"\n1,,bad\n2,95,last\n");
        var rows = measurements.findBySeanceIdOrderByIndexMesure(receipt.seanceId());
        assertThat(rows).extracting(row -> row.getIndexMesure()).containsExactly(0, 2);
        assertThat(rows).extracting(row -> row.getCsvLineNumber()).containsExactly(2L, 5L);
    }
}
