package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import ma.emsi.cardioview.simulation.BpmSequence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static ma.emsi.cardioview.backend.execution.ExecutionCommand.endAtOrAfterStart;

@Service
class SimulationPilotage {
    private static final Logger log = LoggerFactory.getLogger(SimulationPilotage.class);

    private final ExecutionService executions;
    private final SimulationProgress progress;
    private final SimulationScheduler scheduler;
    private final Map<Long, ActiveSimulation> active = new ConcurrentHashMap<>();
    private final Object[] locks = new Object[32];

    SimulationPilotage(ExecutionService executions, SimulationProgress progress, SimulationScheduler scheduler) {
        this.executions = executions;
        this.progress = progress;
        this.scheduler = scheduler;
        Arrays.setAll(locks, index -> new Object());
    }

    ExecutionView command(long id, ExecutionCommand command) {
        synchronized (lockFor(id)) {
            var simulation = active.get(id);
            // La méthode transactionnelle revient après commit. Le verrou local couvre aussi
            // la mise à jour du planificateur, pour qu'aucun point ne passe entre ces deux étapes.
            ExecutionView result = executions.command(id, command, simulation != null, scheduler.utcNow());
            switch (command) {
                case DEMARRER -> {
                    simulation = new ActiveSimulation(result, scheduler.nanoTime());
                    active.put(id, simulation);
                    armOrFail(simulation);
                }
                case PAUSE -> {
                    simulation.state = result.etat();
                    simulation.pausedAt = scheduler.nanoTime();
                    simulation.cancelTask();
                }
                case REPRENDRE -> {
                    simulation.state = result.etat();
                    simulation.startNanos += scheduler.nanoTime() - simulation.pausedAt;
                    armOrFail(simulation);
                }
                case ARRETER -> {
                    if (simulation != null) {
                        discard(simulation);
                    }
                }
            }
            return result;
        }
    }

    private void armOrFail(ActiveSimulation simulation) {
        try {
            arm(simulation);
        } catch (RejectedExecutionException failure) {
            interrupt(simulation, failure);
            throw failure;
        }
    }

    private void arm(ActiveSimulation simulation) {
        long offset = TimeUnit.SECONDS.toNanos(simulation.sequence.nextElapsedSeconds());
        long elapsed = scheduler.nanoTime() - simulation.startNanos;
        Object ticket = new Object();
        simulation.ticket = ticket;
        simulation.task = scheduler.schedule(() -> tick(simulation, ticket), Math.max(0L, offset - elapsed));
    }

    private void tick(ActiveSimulation simulation, Object ticket) {
        synchronized (lockFor(simulation.id)) {
            if (active.get(simulation.id) != simulation || simulation.ticket != ticket) {
                return;
            }
            try {
                var step = simulation.sequence.advance();
                int nextPosition = step.point() == null
                        ? simulation.state.positionCourante() : step.point().index() + 1;
                var start = simulation.state.dateDebut();
                var next = new ExecutionSnapshot(step.finished() ? EtatExecution.FINISHED : EtatExecution.RUNNING,
                        nextPosition, start, step.finished() ? endAtOrAfterStart(start, scheduler.utcNow()) : null);
                if (!progress.replace(simulation.id, simulation.operatorId, simulation.state, next) || step.finished()) {
                    discard(simulation);
                } else {
                    simulation.state = next;
                    arm(simulation);
                }
            } catch (RuntimeException failure) {
                interrupt(simulation, failure);
            }
        }
    }

    private void interrupt(ActiveSimulation simulation, RuntimeException failure) {
        discard(simulation);
        log.error("Simulation {} interrompue.", simulation.id, failure);
        var current = simulation.state;
        var stopped = ExecutionCommand.ARRETER.apply(current, scheduler.utcNow());
        try {
            progress.replace(simulation.id, simulation.operatorId, current, stopped);
        } catch (RuntimeException persistenceFailure) {
            log.error("Impossible de conserver l'arrêt de la simulation {}.", simulation.id, persistenceFailure);
        }
    }

    private void discard(ActiveSimulation simulation) {
        active.remove(simulation.id, simulation);
        simulation.cancelTask();
    }

    private Object lockFor(long id) {
        return locks[Math.floorMod(Long.hashCode(id), locks.length)];
    }

    private static final class ActiveSimulation {
        private final long id;
        private final long operatorId;
        private final BpmSequence sequence;
        private ExecutionSnapshot state;
        private long startNanos;
        private long pausedAt;
        private Object ticket;
        private Future<?> task;

        private ActiveSimulation(ExecutionView view, long startNanos) {
            id = view.id();
            operatorId = view.operateurId();
            state = view.etat();
            this.startNanos = startNanos;
            var config = view.configuration();
            sequence = new BpmSequence(view.seanceId(), id, new ma.emsi.cardioview.simulation.SimulationParameters(
                    config.dureeSecondes(), config.intervalleSecondes(),
                    ma.emsi.cardioview.simulation.SimulationParameters.Scenario.valueOf(config.scenario().name()),
                    config.bpmInitial(), config.graine()));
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
