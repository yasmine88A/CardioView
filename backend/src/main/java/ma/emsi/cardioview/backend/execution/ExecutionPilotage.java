package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.backend.suivi.SuiviPoint;
import ma.emsi.cardioview.backend.suivi.SuiviState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;

import static ma.emsi.cardioview.backend.execution.ExecutionCommand.endAtOrAfterStart;

@Service
class ExecutionPilotage {
    private static final Logger log = LoggerFactory.getLogger(ExecutionPilotage.class);

    private final ExecutionService executions;
    private final ExecutionProgress progress;
    private final ExecutionScheduler scheduler;
    private final ApplicationEventPublisher events;
    private final Map<Long, ActiveExecution> active = new ConcurrentHashMap<>();
    private final Object[] locks = new Object[32];

    ExecutionPilotage(ExecutionService executions, ExecutionProgress progress, ExecutionScheduler scheduler,
                      ApplicationEventPublisher events) {
        this.executions = executions;
        this.progress = progress;
        this.scheduler = scheduler;
        this.events = events;
        Arrays.setAll(locks, index -> new Object());
    }

    ExecutionView command(long id, ExecutionCommand command) {
        synchronized (lockFor(id)) {
            var execution = active.get(id);
            // Le verrou local couvre le commit et son application au planificateur.
            var result = executions.command(id, command, execution != null, scheduler.utcNow());
            var view = result.view();
            switch (command) {
                case DEMARRER, REPRENDRE -> {
                    if (result.timeline() != null) {
                        execution = new ActiveExecution(view, result.timeline(), scheduler.nanoTime());
                        active.put(id, execution);
                    } else {
                        execution.state = view.etat();
                        execution.startNanos += scheduler.nanoTime() - execution.pausedAt;
                    }
                    armOrFail(execution);
                }
                case PAUSE -> {
                    if (execution != null) {
                        execution.state = view.etat();
                        execution.pausedAt = scheduler.nanoTime();
                        execution.cancelTask();
                    }
                }
                case ARRETER -> {
                    if (execution != null) {
                        discard(execution);
                    }
                }
            }
            events.publishEvent(new SuiviState(id, view.operateurId(), view.source(), view.etat()));
            return view;
        }
    }

    private void armOrFail(ActiveExecution execution) {
        try {
            arm(execution);
        } catch (RejectedExecutionException failure) {
            interrupt(execution, failure);
            throw new SchedulingUnavailable(execution.mode, failure);
        }
    }

    private void arm(ActiveExecution execution) {
        long offset = execution.timeline.nextOffsetNanos();
        long elapsed = scheduler.nanoTime() - execution.startNanos;
        Object ticket = new Object();
        execution.ticket = ticket;
        execution.task = scheduler.schedule(() -> tick(execution, ticket), Math.max(0L, offset - elapsed));
    }

    private void tick(ActiveExecution execution, Object ticket) {
        synchronized (lockFor(execution.id)) {
            if (active.get(execution.id) != execution || execution.ticket != ticket) {
                return;
            }
            try {
                var step = execution.timeline.advance();
                var point = step.point();
                int nextPosition = execution.state.positionCourante() + (point == null ? 0 : 1);
                var start = execution.state.dateDebut();
                var next = new ExecutionSnapshot(step.finished() ? EtatExecution.FINISHED : EtatExecution.RUNNING,
                        nextPosition, start, step.finished() ? endAtOrAfterStart(start, scheduler.utcNow()) : null);
                if (!progress.replace(execution.id, execution.operatorId, execution.mode, execution.state, next, point)) {
                    discard(execution);
                    return;
                }
                execution.state = next;
                if (point != null) {
                    events.publishEvent(new SuiviPoint(execution.id, execution.operatorId, execution.mode, nextPosition,
                            next.etat(), point.index(), point.elapsedSeconds(), point.bpm()));
                } else if (step.finished()) {
                    events.publishEvent(new SuiviState(execution.id, execution.operatorId, execution.mode, next));
                }
                if (step.finished()) {
                    discard(execution);
                } else {
                    arm(execution);
                }
            } catch (RuntimeException failure) {
                interrupt(execution, failure);
            }
        }
    }

    private void interrupt(ActiveExecution execution, RuntimeException failure) {
        discard(execution);
        log.error("Exécution {} interrompue.", execution.id, failure);
        var current = execution.state;
        var stopped = ExecutionCommand.ARRETER.apply(current, scheduler.utcNow());
        try {
            if (progress.replace(execution.id, execution.operatorId, execution.mode, current, stopped, null)) {
                events.publishEvent(new SuiviState(execution.id, execution.operatorId, execution.mode, stopped));
            }
        } catch (RuntimeException persistenceFailure) {
            log.error("Impossible de conserver l'arrêt de l'exécution {}.", execution.id, persistenceFailure);
        }
    }

    @Scheduled(fixedDelay = 1_000)
    void stopDisconnectedSimulations() {
        for (var execution : active.values()) {
            if (execution.mode == SourceType.SIMULATED && !execution.timeline.isAvailable()) {
                synchronized (lockFor(execution.id)) {
                    if (active.get(execution.id) == execution) {
                        interrupt(execution, new IotGateway.Unavailable());
                    }
                }
            }
        }
    }

    private void discard(ActiveExecution execution) {
        active.remove(execution.id, execution);
        execution.cancelTask();
        execution.timeline.close();
    }

    private Object lockFor(long id) {
        return locks[Math.floorMod(Long.hashCode(id), locks.length)];
    }

    static final class SchedulingUnavailable extends RuntimeException {
        private final SourceType mode;

        SchedulingUnavailable(SourceType mode, RejectedExecutionException cause) {
            super(cause);
            this.mode = mode;
        }

        String code() {
            return mode == SourceType.IMPORTED ? "REPLAY_UNAVAILABLE" : "SIMULATION_UNAVAILABLE";
        }
    }

    private static final class ActiveExecution {
        private final long id;
        private final long operatorId;
        private final SourceType mode;
        private final ExecutionTimeline timeline;
        private ExecutionSnapshot state;
        private long startNanos;
        private long pausedAt;
        private Object ticket;
        private Future<?> task;

        private ActiveExecution(ExecutionView view, ExecutionTimeline timeline, long startNanos) {
            id = view.id();
            operatorId = view.operateurId();
            mode = view.source();
            state = view.etat();
            this.timeline = timeline;
            this.startNanos = startNanos;
        }

        private void cancelTask() {
            ticket = null;
            if (task != null) {
                task.cancel(false);
                task = null;
            }
        }
    }
}
