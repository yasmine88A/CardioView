package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.Mesure;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.persistence.ExecutionRepository;
import ma.emsi.cardioview.backend.persistence.MesureRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Écritures internes venant d'une exécution déjà autorisée et démarrée. */
@Service
class ExecutionProgress {
    private final ExecutionRepository executions;

    private final MesureRepository measures;

    ExecutionProgress(ExecutionRepository executions, MesureRepository measures) {
        this.executions = executions;
        this.measures = measures;
    }

    @Transactional
    public boolean replace(long executionId, long operatorId, SourceType mode, ExecutionSnapshot expected,
                           ExecutionSnapshot next, ExecutionTimeline.Point point) {
        var locked = executions.lockOwned(executionId, operatorId);
        if (locked.isEmpty()) {
            return false;
        }
        var execution = locked.get();
        if (execution.getMode() != mode || !execution.snapshot().equals(expected)) {
            return false;
        }
        if (mode == SourceType.SIMULATED && point != null) {
            if (expected.etat() != EtatExecution.RUNNING || point.index() != expected.positionCourante()
                    || next.positionCourante() != expected.positionCourante() + 1) {
                throw new IllegalArgumentException("Position de mesure simulée incohérente.");
            }
            measures.save(Mesure.simulee(execution, point.index(), point.elapsedSeconds(), point.bpm()));
        }
        execution.conserverEtat(next);
        return true;
    }
}
