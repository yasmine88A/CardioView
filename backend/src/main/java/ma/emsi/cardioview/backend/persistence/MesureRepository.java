package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Mesure;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface MesureRepository extends JpaRepository<Mesure, Long> {
    List<Mesure> findBySeanceIdOrderByIndexMesure(Long seanceId);
    long countBySeanceId(Long seanceId);

    @Query(value = """
            SELECT * FROM cardioview.mesure WHERE seance_id = :seanceId AND source = 'IMPORTED'
            ORDER BY elapsed_seconds LIMIT :count OFFSET :offset
            """, nativeQuery = true)
    List<Mesure> importedPlaybackWindow(@Param("seanceId") long seanceId, @Param("offset") int offset,
                                        @Param("count") int count);

    @Query(value = """
            SELECT * FROM cardioview.mesure WHERE execution_id = :executionId AND source = 'SIMULATED'
                AND index_mesure >= :fromIndex AND index_mesure < :endIndex
            ORDER BY index_mesure
            """, nativeQuery = true)
    List<Mesure> simulatedPlaybackWindow(@Param("executionId") long executionId, @Param("fromIndex") int fromIndex,
                                         @Param("endIndex") int endIndex);

    Optional<Mesure> findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(Long seanceId,
                                                                                          BigDecimal elapsedSeconds);

    Optional<Mesure> findFirstBySeanceIdOrderByElapsedSecondsDesc(Long seanceId);

    List<Mesure> findBySeanceIdOrderByElapsedSecondsAsc(Long seanceId, Pageable page);
}
