package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.persistence.ExecutionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Écritures internes venant d'une exécution déjà autorisée et démarrée. */
@Service
class ExecutionProgress {
    private final ExecutionRepository executions;

    ExecutionProgress(ExecutionRepository executions) {
        this.executions = executions;
    }

    @Transactional
    public boolean replace(long executionId, long operatorId, SourceType mode, ExecutionSnapshot expected,
                           ExecutionSnapshot next) {
        var locked = executions.lockOwned(executionId, operatorId);
        if (locked.isEmpty()) {
            return false;
        }
        var execution = locked.get();
        if (execution.getMode() != mode || !execution.snapshot().equals(expected)) {
            return false;
        }
        execution.conserverEtat(next);
        return true;
    }
}
