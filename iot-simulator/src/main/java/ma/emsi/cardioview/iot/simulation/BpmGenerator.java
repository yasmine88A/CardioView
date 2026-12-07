package ma.emsi.cardioview.iot.simulation;

import ma.emsi.cardioview.simulation.BpmSequence;
import ma.emsi.cardioview.simulation.SimulatedMeasurement;
import ma.emsi.cardioview.simulation.SimulationParameters;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Service
public final class BpmGenerator {
    interface Scheduler {
        long nanoTime();

        void schedule(Runnable task, long delayNanos);
    }

    private final Scheduler scheduler;

    BpmGenerator(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    /**
     * Émet les points dans l'ordre sur le planificateur. La fin est signalée après
     * la durée prévue et après livraison du dernier point. Le consommateur doit
     * rendre la main rapidement pour éviter de retarder les autres échéances.
     */
    public CompletionStage<Void> generate(long seanceId, long executionId, SimulationParameters parameters,
                                          Consumer<SimulatedMeasurement> consumer) {
        Objects.requireNonNull(consumer, "Consommateur des mesures obligatoire");
        var generation = new Generation(new BpmSequence(seanceId, executionId, parameters), consumer);
        generation.scheduleNext();
        return generation.completion.minimalCompletionStage();
    }

    private final class Generation {
        private final BpmSequence sequence;
        private final Consumer<SimulatedMeasurement> consumer;
        private final CompletableFuture<Void> completion = new CompletableFuture<>();
        private final long startNanos = scheduler.nanoTime();

        private Generation(BpmSequence sequence, Consumer<SimulatedMeasurement> consumer) {
            this.sequence = sequence;
            this.consumer = consumer;
        }

        private void scheduleNext() {
            long offsetNanos = TimeUnit.SECONDS.toNanos(sequence.nextElapsedSeconds());
            long waitedNanos = scheduler.nanoTime() - startNanos;
            try {
                scheduler.schedule(this::emitOrComplete, Math.max(0L, offsetNanos - waitedNanos));
            } catch (RuntimeException failure) {
                completion.completeExceptionally(failure);
            }
        }

        private void emitOrComplete() {
            try {
                var step = sequence.advance();
                if (step.point() != null) {
                    consumer.accept(step.point());
                }
                if (step.finished()) {
                    completion.complete(null);
                } else {
                    scheduleNext();
                }
            } catch (RuntimeException failure) {
                completion.completeExceptionally(failure);
            }
        }
    }
}
