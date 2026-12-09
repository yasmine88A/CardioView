package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.SourceType;

import java.math.BigDecimal;
import java.util.List;

/** Une page du préfixe déjà parcouru, dans l'ordre de diffusion de cette exécution. */
public record ExecutionMeasurements(long executionId, SourceType source, EtatExecution etat,
                                    int positionCourante, int nextPosition, List<Point> points) {
    public record Point(int position, int index, BigDecimal elapsedSeconds, BigDecimal bpm) { }
}
