package ma.emsi.cardioview.backend.persistence;

import org.flywaydb.core.Flyway;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.sql.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

/** Une base neuve est conservée après chaque vérification V3 -> V4 ; aucune base n'est effacée. */
@EnabledIfSystemProperty(named = "cardioview.c318.integration", matches = "true")
class PersistenceMigrationTest {
    @Test
    void v4PreservesAllExistingV3RowsAndIsIdempotent() throws Exception {
        String password = System.getenv("POSTGRES_PASSWORD");
        assertThat(password).as("POSTGRES_PASSWORD fourni hors Git").isNotBlank();
        String database = "cardioview_test_c3_18_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String url = IsolatedPostgres.jdbcUrl(database, 55435);
        try (Connection admin = DriverManager.getConnection(IsolatedPostgres.jdbcUrl("postgres", 55435), "cardioview", password);
             Statement sql = admin.createStatement()) {
            sql.execute("CREATE DATABASE " + database);
        }
        Flyway before = Flyway.configure().dataSource(url, "cardioview", password)
                .defaultSchema("cardioview").schemas("cardioview").target("3").load();
        assertThat(before.migrate().migrationsExecuted).isEqualTo(3);
        Map<String, String> fingerprints;
        try (Connection connection = DriverManager.getConnection(url, "cardioview", password);
             Statement sql = connection.createStatement()) {
            sql.execute("""
                    INSERT INTO cardioview.utilisateur(id,nom,login,password_hash,actif)
                    VALUES (10000,'Fixture migration','fixture-migration','{disabled}',false);
                    INSERT INTO cardioview.utilisateur_role(utilisateur_id,role_id)
                    SELECT 10000,id FROM cardioview.role WHERE code='RESPONSABLE_DONNEES';
                    INSERT INTO cardioview.seance(id,createur_id,source,date_creation,nom_fichier,
                        reference_source,csv_sha256,csv_content,bilan_import,nb_lignes_lues,nb_lignes_rejetees,nb_mesures)
                    VALUES (10000,10000,'IMPORTED','2026-01-01','fixture.csv','urn:test:c3-18-migration',
                        repeat('a',64),convert_to('Time [s],HR','UTF8'),
                        '{"canProceed":true,"allRowsRead":true}',2,0,2);
                    INSERT INTO cardioview.mesure(seance_id,index_mesure,elapsed_seconds,bpm,qualite,csv_line_number)
                    VALUES (10000,0,0,94,'VALIDATED',2),(10000,1,1,95,'VALIDATED',3);
                    """);
            fingerprints = fingerprints(sql);
        }
        Flyway after = Flyway.configure().dataSource(url, "cardioview", password)
                .defaultSchema("cardioview").schemas("cardioview").load();
        assertThat(after.migrate().migrationsExecuted).isEqualTo(1);
        after.validate();
        try (Connection connection = DriverManager.getConnection(url, "cardioview", password);
             Statement sql = connection.createStatement()) {
            assertThat(fingerprints(sql)).isEqualTo(fingerprints);
            try (ResultSet rows = sql.executeQuery("""
                    SELECT count(*) FROM information_schema.tables WHERE table_schema='cardioview'
                    AND table_name IN ('execution','configuration_simulation','resultat_modele')
                    """)) {
                rows.next();
                assertThat(rows.getInt(1)).isEqualTo(3);
            }
        }
        assertThat(after.migrate().migrationsExecuted).isZero();
        System.out.println("C3-18 : V3 -> V4 vérifiée, données conservées dans " + database);
    }

    private Map<String, String> fingerprints(Statement sql) throws SQLException {
        Map<String, String> values = new LinkedHashMap<>();
        for (String table : new String[]{"utilisateur", "role", "utilisateur_role", "seance", "mesure"}) {
            try (ResultSet rows = sql.executeQuery("SELECT md5(coalesce(string_agg(row_data,E'\\n' ORDER BY row_data),'')) "
                    + "FROM (SELECT to_jsonb(t)::text AS row_data FROM cardioview." + table + " t) snapshot")) {
                rows.next();
                values.put(table, rows.getString(1));
            }
        }
        return values;
    }
}
