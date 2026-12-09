package ma.emsi.cardioview.backend.execution;

import java.math.BigDecimal;

/** Échéances en temps actif, propres à une exécution. */
interface ExecutionTimeline {
    long nextOffsetNanos();

    Step advance();

    default boolean isAvailable() { return true; }

    default void close() { }

    record Point(int index, BigDecimal elapsedSeconds, BigDecimal bpm) { }

    record Step(Point point, boolean finished) { }
}
