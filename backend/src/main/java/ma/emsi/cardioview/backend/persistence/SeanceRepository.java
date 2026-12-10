package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Seance;
import ma.emsi.cardioview.backend.domain.SourceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface SeanceRepository extends JpaRepository<Seance, Long> {
    @Query(value = """
            SELECT s.id, s.source, s.date_creation AS "dateCreation", s.nom_fichier AS "nomFichier",
                COALESCE(s.nb_mesures, 0) AS "nbMesures",
                CASE WHEN s.source = 'IMPORTED' THEN
                    (SELECT max(m.elapsed_seconds) FROM cardioview.mesure m WHERE m.seance_id = s.id)
                ELSE
                    (SELECT c.duree_secondes FROM cardioview.execution e
                     JOIN cardioview.configuration_simulation c ON c.id = e.configuration_simulation_id
                     WHERE e.seance_id = s.id ORDER BY e.id LIMIT 1)
                END AS "dureeSecondes"
            FROM cardioview.seance s
            WHERE s.createur_id = :owner AND s.source = COALESCE(:source, s.source)
            ORDER BY s.date_creation DESC, s.id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<ListRow> listOwned(@Param("owner") Long owner, @Param("source") String source,
                            @Param("limit") int limit, @Param("offset") long offset);

    interface ListRow {
        Long getId();
        String getSource();
        LocalDateTime getDateCreation();
        String getNomFichier();
        Long getNbMesures();
        BigDecimal getDureeSecondes();
    }

    @Query("select s.source as source, s.nomFichier as nomFichier from Seance s where s.id = :id")
    Optional<HistorySession> historySession(@Param("id") long id);

    interface HistorySession {
        SourceType getSource();
        String getNomFichier();
    }

    boolean existsByIdAndCreateurId(Long id, Long createurId);
    Optional<Seance> findByCreateurIdAndCsvSha256(Long createurId, String sha256);
}
