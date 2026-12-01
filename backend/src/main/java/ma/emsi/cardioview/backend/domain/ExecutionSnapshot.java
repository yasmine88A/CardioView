package ma.emsi.cardioview.backend.domain;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Instantané fourni par le futur moteur, dates UTC à la précision PostgreSQL. */
public record ExecutionSnapshot(EtatExecution etat, int positionCourante,
                                LocalDateTime dateDebut, LocalDateTime dateFin) {
    public ExecutionSnapshot {
        if (etat == null || positionCourante < 0) {
            throw new IllegalArgumentException("État ou position invalide.");
        }
        dateDebut = dateDebut == null ? null : dateDebut.truncatedTo(ChronoUnit.MICROS);
        dateFin = dateFin == null ? null : dateFin.truncatedTo(ChronoUnit.MICROS);
        boolean prepared = etat == EtatExecution.PREPARED;
        boolean terminal = etat == EtatExecution.STOPPED || etat == EtatExecution.FINISHED;
        if ((prepared && (positionCourante != 0 || dateDebut != null || dateFin != null))
                || (!prepared && dateDebut == null)
                || (terminal != (dateFin != null))
                || (dateFin != null && dateFin.isBefore(dateDebut))) {
            throw new IllegalArgumentException("Dates ou position incohérentes avec l'état.");
        }
    }
}
