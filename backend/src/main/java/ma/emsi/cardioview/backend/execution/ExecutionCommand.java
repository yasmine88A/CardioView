package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;

import java.time.LocalDateTime;
import java.util.Set;

import static ma.emsi.cardioview.backend.domain.EtatExecution.*;

enum ExecutionCommand {
    DEMARRER(RUNNING, PREPARED),
    PAUSE(PAUSED, RUNNING),
    REPRENDRE(RUNNING, PAUSED),
    ARRETER(STOPPED, RUNNING, PAUSED);

    private final EtatExecution target;
    private final Set<EtatExecution> allowed;

    ExecutionCommand(EtatExecution target, EtatExecution... allowed) {
        this.target = target;
        this.allowed = Set.of(allowed);
    }

    ExecutionSnapshot apply(ExecutionSnapshot current, LocalDateTime now) {
        if (!allowed.contains(current.etat())) {
            throw new ExecutionConflict("INVALID_EXECUTION_TRANSITION",
                    "Cette commande est incompatible avec l'état " + current.etat() + ".");
        }
        LocalDateTime start = this == DEMARRER ? now : current.dateDebut();
        LocalDateTime end = this == ARRETER ? endAtOrAfterStart(start, now) : null;
        return new ExecutionSnapshot(target, current.positionCourante(), start, end);
    }

    static LocalDateTime endAtOrAfterStart(LocalDateTime start, LocalDateTime now) {
        return now.isBefore(start) ? start : now;
    }
}
