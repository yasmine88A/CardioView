package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Execution;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ExecutionRepository extends JpaRepository<Execution, Long> {
    Optional<Execution> findByIdAndOperateurId(Long id, Long operateurId);

    @Query(value = """
            SELECT e.id, e.seance_id AS "seanceId", s.nom_fichier AS "nomFichier", e.mode AS source,
                e.etat, e.position_courante AS "positionCourante", s.date_creation AS "dateCreationSeance"
            FROM cardioview.execution e
            JOIN cardioview.seance s ON s.id = e.seance_id
            WHERE e.operateur_id = :owner AND s.createur_id = :owner AND e.mode = COALESCE(:source, e.mode)
                AND e.seance_id = COALESCE(:seanceId, e.seance_id)
            ORDER BY e.id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<ListRow> listOwned(@Param("owner") Long owner, @Param("source") String source,
                            @Param("seanceId") Long seanceId, @Param("limit") int limit, @Param("offset") long offset);

    interface ListRow {
        Long getId();
        Long getSeanceId();
        String getNomFichier();
        String getSource();
        String getEtat();
        Integer getPositionCourante();
        LocalDateTime getDateCreationSeance();
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Execution e where e.id = :id and e.operateur.id = :operateurId")
    Optional<Execution> lockOwned(@Param("id") Long id, @Param("operateurId") Long operateurId);
}
