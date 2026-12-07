package ma.emsi.cardioview.iot.simulation;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static ma.emsi.cardioview.iot.simulation.SimulationParameters.Scenario.STABLE;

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
        if (seanceId <= 0 || executionId <= 0) {
            throw new IllegalArgumentException("Les identifiants de séance et d'exécution doivent être positifs.");
        }
        Objects.requireNonNull(parameters, "Configuration de simulation obligatoire");
        Objects.requireNonNull(consumer, "Consommateur des mesures obligatoire");

        Generation generation = new Generation(seanceId, executionId, parameters, consumer);
        generation.scheduleNext();
        return generation.completion.minimalCompletionStage();
    }

    private final class Generation {
        private final long seanceId;
        private final long executionId;
        private final SimulationParameters parameters;
        private final Consumer<SimulatedMeasurement> consumer;
        private final CompletableFuture<Void> completion = new CompletableFuture<>();
        private final SplittableRandom random;
        private final BigDecimal signedAmplitude;
        private final int pointCount;
        private final long startNanos;
        private int nextIndex;

        private Generation(long seanceId, long executionId, SimulationParameters parameters,
                           Consumer<SimulatedMeasurement> consumer) {
            this.seanceId = seanceId;
            this.executionId = executionId;
            this.parameters = parameters;
            this.consumer = consumer;
            random = parameters.graine() == null ? new SplittableRandom() : new SplittableRandom(parameters.graine());
            signedAmplitude = switch (parameters.scenario()) {
                case STABLE -> BigDecimal.ZERO;
                case HAUSSE -> BigDecimal.valueOf(random.nextInt(500, 1501), 4);
                case BAISSE -> BigDecimal.valueOf(-random.nextInt(500, 1501), 4);
            };
            pointCount = parameters.dureeSecondes() / parameters.intervalleSecondes();
            startNanos = scheduler.nanoTime();
        }

        private void scheduleNext() {
            int elapsedSeconds = nextIndex < pointCount
                    ? (nextIndex + 1) * parameters.intervalleSecondes()
                    : parameters.dureeSecondes();
            long offsetNanos = TimeUnit.SECONDS.toNanos(elapsedSeconds);
            long waitedNanos = scheduler.nanoTime() - startNanos;
            try {
                scheduler.schedule(() -> emitOrComplete(elapsedSeconds), Math.max(0L, offsetNanos - waitedNanos));
            } catch (RuntimeException failure) {
                completion.completeExceptionally(failure);
            }
        }

        private void emitOrComplete(int elapsedSeconds) {
            if (nextIndex < pointCount) {
                try {
                    consumer.accept(new SimulatedMeasurement(seanceId, executionId, nextIndex,
                            elapsedSeconds, bpmAt(elapsedSeconds)));
                } catch (RuntimeException failure) {
                    completion.completeExceptionally(failure);
                    return;
                }
                nextIndex++;
            }

            if (elapsedSeconds == parameters.dureeSecondes()) {
                completion.complete(null);
            } else {
                scheduleNext();
            }
        }

        private BigDecimal bpmAt(int elapsedSeconds) {
            BigDecimal variation;
            if (parameters.scenario() == STABLE) {
                variation = BigDecimal.valueOf(random.nextInt(-200, 201), 4);
            } else {
                BigDecimal progress = BigDecimal.valueOf(elapsedSeconds)
                        .divide(BigDecimal.valueOf(parameters.dureeSecondes()), MathContext.DECIMAL128);
                variation = signedAmplitude.multiply(progress);
            }
            return parameters.bpmInitial().multiply(BigDecimal.ONE.add(variation));
        }
    }
}
