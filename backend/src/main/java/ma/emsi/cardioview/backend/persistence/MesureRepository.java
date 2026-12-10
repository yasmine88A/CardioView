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
    String HISTORY_SCOPE = """
            FROM cardioview.mesure
            WHERE seance_id = :seanceId AND execution_id IS NOT DISTINCT FROM CAST(:executionId AS bigint)
            """;
    String HISTORY_PERIOD = " AND elapsed_seconds BETWEEN :start AND :end ";

    @Query(value = "SELECT max(elapsed_seconds) " + HISTORY_SCOPE, nativeQuery = true)
    Optional<BigDecimal> historyDuration(@Param("seanceId") long seanceId, @Param("executionId") Long executionId);

    @Query(value = "SELECT count(*) " + HISTORY_SCOPE + HISTORY_PERIOD, nativeQuery = true)
    long historyCount(@Param("seanceId") long seanceId, @Param("executionId") Long executionId,
                      @Param("start") BigDecimal start, @Param("end") BigDecimal end);

    @Query(value = "SELECT * " + HISTORY_SCOPE + HISTORY_PERIOD
            + " ORDER BY elapsed_seconds LIMIT :limit OFFSET :offset", nativeQuery = true)
    List<Mesure> historyRows(@Param("seanceId") long seanceId, @Param("executionId") Long executionId,
                            @Param("start") BigDecimal start, @Param("end") BigDecimal end,
                            @Param("limit") int limit, @Param("offset") long offset);

    @Query(value = """
            WITH ordered AS (
                SELECT elapsed_seconds AS "elapsedSeconds", bpm,
                    row_number() OVER (ORDER BY elapsed_seconds) AS rn, count(*) OVER () AS total
            """ + HISTORY_SCOPE + HISTORY_PERIOD + """
            )
            SELECT "elapsedSeconds", bpm FROM ordered
            WHERE total <= 500 OR rn = total OR mod(rn - 1, (total + 498) / 499) = 0
            ORDER BY rn
            """, nativeQuery = true)
    List<HistoryPoint> historyChart(@Param("seanceId") long seanceId, @Param("executionId") Long executionId,
                                    @Param("start") BigDecimal start, @Param("end") BigDecimal end);

    interface HistoryPoint {
        BigDecimal getElapsedSeconds();
        BigDecimal getBpm();
    }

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
