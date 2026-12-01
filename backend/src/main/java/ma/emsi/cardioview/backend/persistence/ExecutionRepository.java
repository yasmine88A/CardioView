package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Execution;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface ExecutionRepository extends JpaRepository<Execution, Long> {
    Optional<Execution> findByIdAndOperateurId(Long id, Long operateurId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Execution e where e.id = :id and e.operateur.id = :operateurId")
    Optional<Execution> lockOwned(@Param("id") Long id, @Param("operateurId") Long operateurId);
}
