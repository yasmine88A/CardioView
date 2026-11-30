package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.Execution;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionRepository extends JpaRepository<Execution, Long> {
}
