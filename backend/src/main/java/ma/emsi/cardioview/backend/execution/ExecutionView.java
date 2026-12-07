package ma.emsi.cardioview.backend.execution;

import com.fasterxml.jackson.annotation.JsonInclude;
import ma.emsi.cardioview.backend.csv.CsvValidationReport;
import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.backend.domain.SourceType;

/** Lecture détachée sans entité JPA, archive CSV ou information d'authentification. */
public record ExecutionView(Long id, Long seanceId, Long operateurId, SourceType source,
                            ExecutionSnapshot etat, SimulationParameters configuration,
                            CsvValidationReport bilanImport,
                            @JsonInclude(JsonInclude.Include.NON_NULL) ReplayMeasurement derniereMesureRelue) {
}
