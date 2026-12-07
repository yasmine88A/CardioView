package ma.emsi.cardioview.backend.execution;

/** Échéances en temps actif, propres à une exécution. */
interface ExecutionTimeline {
    long nextOffsetNanos();

    Step advance();

    record Step(boolean emitted, boolean finished) { }
}
