package ma.emsi.cardioview.iot.simulation;

import ma.emsi.cardioview.simulation.SimulatedMeasurement;
import ma.emsi.cardioview.simulation.SimulationParameters;
import ma.emsi.cardioview.simulation.SimulationParameters.Scenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Stream;

import static ma.emsi.cardioview.simulation.SimulationParameters.Scenario.STABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BpmGeneratorTest {
    private static final BigDecimal INITIAL_BPM = new BigDecimal("78");
    private final VirtualScheduler scheduler = new VirtualScheduler();
    private final BpmGenerator generator = new BpmGenerator(scheduler);

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void followsArtificialScenarioAndLabelsEachPoint(Scenario scenario) {
        List<SimulatedMeasurement> points = new ArrayList<>();
        var completion = generator.generate(10, 20, new SimulationParameters(8, 2, scenario, INITIAL_BPM, 42L),
                points::add).toCompletableFuture();

        scheduler.advanceTo(Duration.ofSeconds(8));

        assertThat(completion).isCompleted();
        assertThat(points).extracting(SimulatedMeasurement::index).containsExactly(0, 1, 2, 3);
        assertThat(points).extracting(SimulatedMeasurement::elapsedSeconds).containsExactly(2, 4, 6, 8);
        BigDecimal previousBpm = INITIAL_BPM;
        for (SimulatedMeasurement point : points) {
            assertThat(point.seanceId()).isEqualTo(10);
            assertThat(point.executionId()).isEqualTo(20);
            assertThat(point.sourceType()).isEqualTo(SimulatedMeasurement.SourceType.SIMULATED);
            switch (scenario) {
                case STABLE -> assertThat(point.bpm()).isBetween(new BigDecimal("76.44"), new BigDecimal("79.56"));
                case HAUSSE -> assertThat(point.bpm()).isGreaterThan(previousBpm).isLessThanOrEqualTo(new BigDecimal("89.70"));
                case BAISSE -> assertThat(point.bpm()).isLessThan(previousBpm).isGreaterThanOrEqualTo(new BigDecimal("66.30"));
            }
            previousBpm = point.bpm();
        }

        System.out.printf("C3-10 %s | %s%n", scenario, points.stream()
                .map(point -> "%d:%ds:%s:%s".formatted(point.index(), point.elapsedSeconds(),
                        point.bpm().stripTrailingZeros().toPlainString(), point.sourceType()))
                .toList());
    }

    @Test
    void emitsAtEachFullIntervalAndFinishesAtTheConfiguredDuration() {
        List<SimulatedMeasurement> points = new ArrayList<>();
        var completion = generator.generate(1, 2, stable(5, 2, 42L), points::add).toCompletableFuture();

        scheduler.advanceTo(Duration.ofMillis(1999));
        assertThat(points).isEmpty();
        assertThat(completion).isNotDone();

        scheduler.advanceTo(Duration.ofSeconds(2));
        assertThat(points).extracting(SimulatedMeasurement::elapsedSeconds).containsExactly(2);

        scheduler.advanceTo(Duration.ofMillis(3999));
        assertThat(points).hasSize(1);

        scheduler.advanceTo(Duration.ofMillis(4999));
        assertThat(points).extracting(SimulatedMeasurement::elapsedSeconds).containsExactly(2, 4);
        assertThat(completion).isNotDone();

        scheduler.advanceTo(Duration.ofSeconds(5));
        assertThat(completion).isCompleted();
        assertThat(scheduler.pending).isEmpty();
        scheduler.advanceTo(Duration.ofSeconds(20));
        assertThat(points).hasSize(2);
    }

    @Test
    void deliversPointOnDurationBoundaryBeforeSignallingCompletion() {
        List<String> events = new ArrayList<>();
        generator.generate(1, 2, stable(4, 2, 42L), point -> events.add("point " + point.index()))
                .thenRun(() -> events.add("fin"));

        scheduler.advanceTo(Duration.ofSeconds(4));

        assertThat(events).containsExactly("point 0", "point 1", "fin");
        assertThat(scheduler.pending).isEmpty();
    }

    @Test
    void completesWithoutPointsWhenIntervalExceedsDuration() {
        List<SimulatedMeasurement> points = new ArrayList<>();
        var completion = generator.generate(1, 2, stable(2, 3, 42L), points::add).toCompletableFuture();

        scheduler.advanceTo(Duration.ofMillis(1999));
        assertThat(completion).isNotDone();

        scheduler.advanceTo(Duration.ofSeconds(2));
        assertThat(completion).isCompleted();
        assertThat(points).isEmpty();
        assertThat(scheduler.pending).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void usesOneRandomSequencePerRunEvenWhenExecutionsOverlap(Scenario scenario) {
        List<SimulatedMeasurement> first = new ArrayList<>();
        List<SimulatedMeasurement> second = new ArrayList<>();
        List<SimulatedMeasurement> otherSeed = new ArrayList<>();
        var firstCompletion = generator.generate(1, 10, new SimulationParameters(8, 2, scenario, INITIAL_BPM, -42L), first::add).toCompletableFuture();
        scheduler.advanceTo(Duration.ofSeconds(1));

        var secondCompletion = generator.generate(1, 11, new SimulationParameters(8, 2, scenario, INITIAL_BPM, -42L), second::add).toCompletableFuture();
        var otherCompletion = generator.generate(3, 12, new SimulationParameters(8, 2, scenario, INITIAL_BPM, 43L), otherSeed::add).toCompletableFuture();
        scheduler.advanceTo(Duration.ofSeconds(8));

        assertThat(firstCompletion).isCompleted();
        assertThat(secondCompletion).isNotDone();
        assertThat(otherCompletion).isNotDone();
        scheduler.advanceTo(Duration.ofSeconds(9));

        assertThat(secondCompletion).isCompleted();
        assertThat(otherCompletion).isCompleted();
        assertThat(first).allMatch(point -> point.seanceId() == 1 && point.executionId() == 10);
        assertThat(second).allMatch(point -> point.seanceId() == 1 && point.executionId() == 11);
        assertThat(otherSeed).allMatch(point -> point.seanceId() == 3 && point.executionId() == 12);
        assertThat(first).extracting(SimulatedMeasurement::index).containsExactly(0, 1, 2, 3);
        assertThat(second).extracting(SimulatedMeasurement::index).containsExactly(0, 1, 2, 3);
        assertThat(second).extracting(SimulatedMeasurement::elapsedSeconds).containsExactly(2, 4, 6, 8);
        assertThat(bpms(second)).isEqualTo(bpms(first));
        assertThat(bpms(otherSeed)).isNotEqualTo(bpms(first));
    }

    @Test
    void acceptsAnAbsentSeedAndKeepsSmallPositiveBpmPositive() {
        List<SimulatedMeasurement> points = new ArrayList<>();
        var parameters = new SimulationParameters(4, 2, Scenario.BAISSE, new BigDecimal("0.0001"), null);

        var completion = generator.generate(1, 2, parameters, points::add).toCompletableFuture();
        scheduler.advanceTo(Duration.ofSeconds(4));

        assertThat(completion).isCompleted();
        assertThat(points).hasSize(2).allSatisfy(point -> assertThat(point.bpm()).isPositive());
        assertThat(points.getLast().bpm()).isLessThan(points.getFirst().bpm());
    }

    @Test
    void anchorsCadenceToTheStartEvenWhenTheConsumerTakesTime() {
        List<Long> callbackTimes = new ArrayList<>();
        var completion = generator.generate(1, 2, stable(6, 2, 42L), point -> {
            callbackTimes.add(scheduler.nanoTime());
            scheduler.nowNanos += Duration.ofMillis(350).toNanos();
        }).toCompletableFuture();

        scheduler.advanceTo(Duration.ofSeconds(6));

        assertThat(callbackTimes).containsExactly(Duration.ofSeconds(2).toNanos(),
                Duration.ofSeconds(4).toNanos(), Duration.ofSeconds(6).toNanos());
        assertThat(completion).isCompleted();
    }

    @Test
    void canScheduleTheLargestSupportedInterval() {
        int seconds = Integer.MAX_VALUE;
        List<SimulatedMeasurement> points = new ArrayList<>();
        var completion = generator.generate(1, 2, stable(seconds, seconds, Long.MIN_VALUE), points::add)
                .toCompletableFuture();

        scheduler.advanceTo(Duration.ofSeconds(seconds).minusNanos(1));
        assertThat(points).isEmpty();
        assertThat(completion).isNotDone();

        scheduler.advanceTo(Duration.ofSeconds(seconds));
        assertThat(completion).isCompleted();
        assertThat(points).extracting(SimulatedMeasurement::elapsedSeconds).containsExactly(seconds);
    }

    @Test
    void signalsAConsumerFailureAndStopsEmitting() {
        List<Integer> indices = new ArrayList<>();
        var failure = new IllegalStateException("Consommateur indisponible");
        var completion = generator.generate(1, 2, stable(8, 2, 42L), point -> {
            indices.add(point.index());
            throw failure;
        }).toCompletableFuture();

        scheduler.advanceTo(Duration.ofSeconds(10));

        assertThat(completion).isCompletedExceptionally();
        assertThat(completion).failsWithin(Duration.ZERO).withThrowableThat().withCause(failure);
        assertThat(indices).containsExactly(0);
        assertThat(scheduler.pending).isEmpty();
    }

    @Test
    void signalsWhenSchedulingIsUnavailable() {
        var failure = new RejectedExecutionException("Planificateur indisponible");
        scheduler.rejection = failure;

        CompletableFuture<Void> completion = generator.generate(1, 2, stable(8, 2, 42L),
                point -> { throw new AssertionError("Aucun point attendu"); }).toCompletableFuture();

        assertThat(completion).isCompletedExceptionally();
        assertThat(completion).failsWithin(Duration.ZERO).withThrowableThat().withCause(failure);
        assertThat(scheduler.pending).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("invalidParameters")
    void validatesTheSimulationParameters(int duration, int interval, Scenario scenario, BigDecimal bpm) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new SimulationParameters(duration, interval, scenario, bpm, null));
    }

    private static Stream<Arguments> invalidParameters() {
        return Stream.of(
                Arguments.of(0, 1, STABLE, INITIAL_BPM),
                Arguments.of(-1, 1, STABLE, INITIAL_BPM),
                Arguments.of(5, 0, STABLE, INITIAL_BPM),
                Arguments.of(5, -1, STABLE, INITIAL_BPM),
                Arguments.of(5, 1, null, INITIAL_BPM),
                Arguments.of(5, 1, STABLE, null),
                Arguments.of(5, 1, STABLE, BigDecimal.ZERO),
                Arguments.of(5, 1, STABLE, BigDecimal.ONE.negate())
        );
    }

    @ParameterizedTest
    @CsvSource({"0,1", "-1,1", "1,0", "1,-1"})
    void rejectsInvalidExecutionOrSessionIdBeforeScheduling(long seanceId, long executionId) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> generator.generate(seanceId, executionId, stable(4, 2, 42L), point -> {}));
        assertThat(scheduler.pending).isEmpty();
    }

    private static SimulationParameters stable(int duration, int interval, Long seed) {
        return new SimulationParameters(duration, interval, STABLE, INITIAL_BPM, seed);
    }

    private static List<BigDecimal> bpms(List<SimulatedMeasurement> points) {
        return points.stream().map(SimulatedMeasurement::bpm).toList();
    }

    private static final class VirtualScheduler implements BpmGenerator.Scheduler {
        private final PriorityQueue<Task> pending = new PriorityQueue<>(Comparator.comparingLong(Task::deadline));
        private long nowNanos;
        private RejectedExecutionException rejection;

        @Override
        public long nanoTime() {
            return nowNanos;
        }

        @Override
        public void schedule(Runnable task, long delayNanos) {
            if (rejection != null) {
                throw rejection;
            }
            pending.add(new Task(nowNanos + delayNanos, task));
        }

        void advanceTo(Duration elapsed) {
            long deadline = elapsed.toNanos();
            while (!pending.isEmpty() && pending.peek().deadline() <= deadline) {
                Task task = pending.remove();
                nowNanos = Math.max(nowNanos, task.deadline());
                task.run().run();
            }
            nowNanos = Math.max(nowNanos, deadline);
        }

        private record Task(long deadline, Runnable run) {}
    }
}
