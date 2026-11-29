package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Seance;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface SeanceRepository extends JpaRepository<Seance, Long> {
    boolean existsByIdAndCreateurId(Long id, Long createurId);
    Optional<Seance> findByCreateurIdAndCsvSha256(Long createurId, String sha256);
}
