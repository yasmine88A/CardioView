package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Mesure;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface MesureRepository extends JpaRepository<Mesure, Long> {
    List<Mesure> findBySeanceIdOrderByIndexMesure(Long seanceId);
    long countBySeanceId(Long seanceId);
}
