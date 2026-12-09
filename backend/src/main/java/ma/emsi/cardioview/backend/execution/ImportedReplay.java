package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.persistence.MesureRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/** Relecture en ordre temporel avec un seul point d'avance par exécution. */
@Service
class ImportedReplay {
    private static final BigDecimal BEFORE_FIRST = BigDecimal.ONE.negate();
    private static final BigDecimal MAX_SECONDS = BigDecimal.valueOf(Long.MAX_VALUE, 9);

    private final MesureRepository measures;

    ImportedReplay(MesureRepository measures) {
        this.measures = measures;
    }

    ExecutionTimeline open(long sessionId, int position) {
        BigDecimal previousTime = position == 0 ? BEFORE_FIRST
                : latest(sessionId, position).orElseThrow(ImportedReplay::missingPosition).elapsedSeconds();
        BigDecimal reference = position == 0 ? BigDecimal.ZERO : previousTime;

        var next = after(sessionId, previousTime).orElseThrow(() -> position == 0
                ? new ExecutionConflict("REPLAY_NO_MEASUREMENTS", "Cette séance ne contient aucune mesure à relire.")
                : missingPosition());
        var last = measures.findFirstBySeanceIdOrderByElapsedSecondsDesc(sessionId)
                .orElseThrow(ImportedReplay::missingPosition);
        offsetNanos(last.getElapsedSeconds().subtract(reference));
        return new Timeline(sessionId, reference, next);
    }

    Optional<ReplayMeasurement> latest(long sessionId, int position) {
        if (position == 0) {
            return Optional.empty();
        }
        return measures.findBySeanceIdOrderByElapsedSecondsAsc(sessionId, PageRequest.of(position - 1, 1))
                .stream().findFirst().map(ReplayMeasurement::from);
    }

    static long offsetNanos(BigDecimal seconds) {
        if (seconds.signum() < 0 || seconds.compareTo(MAX_SECONDS) > 0) {
            throw new ExecutionConflict("REPLAY_TIMELINE_UNSUPPORTED",
                    "Le temps écoulé de cette séance dépasse la précision ou la plage de planification disponible.");
        }
        return seconds.movePointRight(9).setScale(0, RoundingMode.CEILING).longValueExact();
    }

    private Optional<ReplayMeasurement> after(long sessionId, BigDecimal previousTime) {
        return measures.findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(sessionId, previousTime)
                .map(ReplayMeasurement::from);
    }

    private static ExecutionConflict missingPosition() {
        return new ExecutionConflict("REPLAY_POSITION_UNAVAILABLE",
                "La position conservée ne permet pas de retrouver le prochain point de cette séance.");
    }

    private final class Timeline implements ExecutionTimeline {
        private final long sessionId;
        private final BigDecimal reference;
        private ReplayMeasurement next;

        private Timeline(long sessionId, BigDecimal reference, ReplayMeasurement next) {
            this.sessionId = sessionId;
            this.reference = reference;
            this.next = next;
        }

        @Override
        public long nextOffsetNanos() {
            return offsetNanos(next.elapsedSeconds().subtract(reference));
        }

        @Override
        public Step advance() {
            var current = next;
            next = after(sessionId, current.elapsedSeconds()).orElse(null);
            return new Step(new Point(current.indexMesure(), current.elapsedSeconds(), current.bpm()), next == null);
        }
    }
}
