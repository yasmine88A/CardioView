package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.ConfigurationSimulation;
import ma.emsi.cardioview.simulation.BpmSequence;
import ma.emsi.cardioview.simulation.SimulationParameters;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

final class SimulationTimeline implements ExecutionTimeline {
    private final BpmSequence sequence;

    SimulationTimeline(long seanceId, long executionId, ConfigurationSimulation config) {
        var parameters = new SimulationParameters(config.getDureeSecondes(), config.getIntervalleSecondes(),
                SimulationParameters.Scenario.valueOf(config.getScenario().name()), config.getBpmInitial(), config.getGraine());
        sequence = new BpmSequence(seanceId, executionId, parameters);
    }

    @Override
    public long nextOffsetNanos() {
        return TimeUnit.SECONDS.toNanos(sequence.nextElapsedSeconds());
    }

    @Override
    public Step advance() {
        var step = sequence.advance();
        var point = step.point();
        return new Step(point == null ? null : new Point(point.index(), BigDecimal.valueOf(point.elapsedSeconds()),
                point.bpm()), step.finished());
    }
}
