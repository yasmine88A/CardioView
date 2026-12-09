package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.ConfigurationSimulation;
import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.simulation.SimulationParameters;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

/** Le backend garde les échéances et vérifie chaque réponse du générateur distant. */
final class SimulationTimeline implements ExecutionTimeline {
    private final long seanceId;
    private final long executionId;
    private final SimulationParameters parameters;
    private final IotGateway.Link link;
    private int index;
    private boolean requested;
    private boolean finished;

    SimulationTimeline(long seanceId, long executionId, ConfigurationSimulation config, IotGateway.Link link) {
        this.seanceId = seanceId;
        this.executionId = executionId;
        this.link = link;
        parameters = new SimulationParameters(config.getDureeSecondes(), config.getIntervalleSecondes(),
                SimulationParameters.Scenario.valueOf(config.getScenario().name()), config.getBpmInitial(), config.getGraine());
    }

    @Override
    public long nextOffsetNanos() {
        return TimeUnit.SECONDS.toNanos(nextSeconds());
    }

    @Override
    public Step advance() {
        long seconds = nextSeconds();
        boolean expectedPoint = (index + 1L) * parameters.intervalleSecondes() <= parameters.dureeSecondes();
        boolean expectedEnd = seconds == parameters.dureeSecondes();
        var setup = requested ? null : parameters;
        requested = true;
        var response = link.next(seanceId, executionId, index, setup);
        if (response.seanceId() != seanceId || response.executionId() != executionId || response.index() != index
                || response.finished() != expectedEnd || (response.point() != null) != expectedPoint) {
            throw new IllegalStateException("Échéance IoT incohérente.");
        }
        var point = response.point();
        if (point != null && (point.seanceId() != seanceId || point.executionId() != executionId
                || point.index() != index || point.elapsedSeconds() != seconds
                || point.bpm() == null || point.bpm().signum() <= 0)) {
            throw new IllegalStateException("Mesure IoT incohérente.");
        }
        finished = response.finished();
        index++;
        return new Step(point == null ? null : new Point(point.index(), BigDecimal.valueOf(seconds), point.bpm()), finished);
    }

    @Override
    public boolean isAvailable() {
        return link.isAvailable();
    }

    @Override
    public void close() {
        if (requested && !finished) {
            link.discard(seanceId, executionId);
        }
    }

    private long nextSeconds() {
        return Math.min((index + 1L) * parameters.intervalleSecondes(), parameters.dureeSecondes());
    }
}
