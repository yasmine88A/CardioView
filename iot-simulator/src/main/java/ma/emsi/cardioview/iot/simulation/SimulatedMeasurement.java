package ma.emsi.cardioview.iot.simulation;

import java.math.BigDecimal;

/** Point artificiel rattaché à sa séance et à son exécution. */
public record SimulatedMeasurement(long seanceId, long executionId, int index,
                                   int elapsedSeconds, BigDecimal bpm) {
    public enum SourceType {
        SIMULATED
    }

    public SourceType sourceType() {
        return SourceType.SIMULATED;
    }
}
