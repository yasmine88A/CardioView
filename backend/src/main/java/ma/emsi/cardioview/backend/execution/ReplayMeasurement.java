package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.Mesure;

import java.math.BigDecimal;

/** Valeur originale d'un point importé, détachée de son entité JPA. */
public record ReplayMeasurement(long id, int indexMesure, BigDecimal elapsedSeconds, BigDecimal bpm,
                                String qualite, long csvLineNumber) {
    static ReplayMeasurement from(Mesure mesure) {
        return new ReplayMeasurement(mesure.getId(), mesure.getIndexMesure(), mesure.getElapsedSeconds(),
                mesure.getBpm(), mesure.getQualite(), mesure.getCsvLineNumber());
    }
}
