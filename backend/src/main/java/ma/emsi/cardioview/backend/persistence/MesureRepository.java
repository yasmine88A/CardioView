package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Mesure;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface MesureRepository extends JpaRepository<Mesure, Long> {
    List<Mesure> findBySeanceIdOrderByIndexMesure(Long seanceId);
    long countBySeanceId(Long seanceId);

    Optional<Mesure> findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(Long seanceId,
                                                                                          BigDecimal elapsedSeconds);

    Optional<Mesure> findFirstBySeanceIdOrderByElapsedSecondsDesc(Long seanceId);

    List<Mesure> findBySeanceIdOrderByElapsedSecondsAsc(Long seanceId, Pageable page);
}
