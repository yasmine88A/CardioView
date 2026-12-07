package ma.emsi.cardioview.simulation;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Objects;
import java.util.SplittableRandom;

import static ma.emsi.cardioview.simulation.SimulationParameters.Scenario.STABLE;

/** Suite artificielle et échéances d'une seule simulation, pilotées par son appelant. */
public final class BpmSequence {
    private final long seanceId;
    private final long executionId;
    private final SimulationParameters parameters;
    private final SplittableRandom random;
    private final BigDecimal signedAmplitude;
    private final int pointCount;
    private int nextIndex;
    private boolean finished;

    public BpmSequence(long seanceId, long executionId, SimulationParameters parameters) {
        if (seanceId <= 0 || executionId <= 0) {
            throw new IllegalArgumentException("Les identifiants de séance et d'exécution doivent être positifs.");
        }
        this.seanceId = seanceId;
        this.executionId = executionId;
        this.parameters = Objects.requireNonNull(parameters, "Configuration de simulation obligatoire");
        random = parameters.graine() == null ? new SplittableRandom() : new SplittableRandom(parameters.graine());
        signedAmplitude = switch (parameters.scenario()) {
            case STABLE -> BigDecimal.ZERO;
            case HAUSSE -> BigDecimal.valueOf(random.nextInt(500, 1501), 4);
            case BAISSE -> BigDecimal.valueOf(-random.nextInt(500, 1501), 4);
        };
        pointCount = parameters.dureeSecondes() / parameters.intervalleSecondes();
    }

    public int nextElapsedSeconds() {
        if (finished) {
            throw new IllegalStateException("La simulation est terminée.");
        }
        return nextIndex < pointCount
                ? (nextIndex + 1) * parameters.intervalleSecondes()
                : parameters.dureeSecondes();
    }

    public Step advance() {
        int elapsed = nextElapsedSeconds();
        SimulatedMeasurement point = null;
        if (nextIndex < pointCount) {
            point = new SimulatedMeasurement(seanceId, executionId, nextIndex, elapsed, bpmAt(elapsed));
            nextIndex++;
        }
        finished = elapsed == parameters.dureeSecondes();
        return new Step(point, finished);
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

    /** Le point est absent lorsque la dernière échéance correspond uniquement à la fin. */
    public record Step(SimulatedMeasurement point, boolean finished) { }
}
