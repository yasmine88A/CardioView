package ma.emsi.cardioview.backend.persistence;

import ma.emsi.cardioview.backend.domain.ConfigurationSimulation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConfigurationSimulationRepository extends JpaRepository<ConfigurationSimulation, Long> {
}
