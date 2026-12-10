package ma.emsi.cardioview.backend.history;

import ma.emsi.cardioview.backend.auth.SeanceAccess;
import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.execution.ExecutionService;
import ma.emsi.cardioview.backend.execution.ExecutionView;
import ma.emsi.cardioview.backend.persistence.MesureRepository;
import ma.emsi.cardioview.backend.persistence.SeanceRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
public class HistoryService {
    private final SeanceAccess access;
    private final SeanceRepository sessions;
    private final ExecutionService executions;
    private final MesureRepository measures;

    public HistoryService(SeanceAccess access, SeanceRepository sessions, ExecutionService executions,
                          MesureRepository measures) {
        this.access = access;
        this.sessions = sessions;
        this.executions = executions;
        this.measures = measures;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Result read(long id, Long executionId, BigDecimal start, BigDecimal end, int page, int size) {
        if (id <= 0 || (executionId != null && executionId <= 0) || page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Identifiant ou pagination invalide.");
        }
        access.requireSuiviAccess(id);
        var session = sessions.historySession(id).orElseThrow(HistoryService::denied);
        ExecutionView execution = null;
        BigDecimal duration;
        if (session.getSource() == SourceType.SIMULATED) {
            if (executionId == null) {
                throw new IllegalArgumentException("Sélectionnez une exécution simulée.");
            }
            execution = executions.read(executionId);
            if (execution.seanceId() != id || execution.source() != SourceType.SIMULATED) {
                throw denied();
            }
            duration = BigDecimal.valueOf(execution.configuration().dureeSecondes());
        } else {
            if (executionId != null) {
                throw new IllegalArgumentException("Une séance importée se consulte indépendamment de ses relectures.");
            }
            duration = measures.historyDuration(id, null).orElse(null);
        }
        requireValidBound(start);
        requireValidBound(end);
        BigDecimal from = start == null ? BigDecimal.ZERO : start;
        BigDecimal to = end == null ? duration == null ? BigDecimal.ZERO : duration : end;
        if (from.compareTo(to) > 0 || duration != null && to.compareTo(duration) > 0) {
            throw new IllegalArgumentException("La période doit être comprise dans la durée de la séance.");
        }

        long available = measures.historyCount(id, executionId, from, to);
        var content = measures.historyRows(id, executionId, from, to, size, (long) page * size).stream()
                .map(row -> new Row(row.getIndexMesure(), row.getElapsedSeconds(), row.getBpm(),
                        row.getQualite(), row.getCsvLineNumber())).toList();
        var chart = measures.historyChart(id, executionId, from, to).stream()
                .map(point -> new Point(point.getElapsedSeconds(), point.getBpm())).toList();
        Long missing = execution == null ? null : missing(execution, from, to, available);
        return new Result(id, executionId, session.getNomFichier(), session.getSource(), duration, from, to,
                available, missing, chart, content, page, size, ((long) page + 1) * size < available);
    }

    private static void requireValidBound(BigDecimal value) {
        if (value != null && (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0
                || value.stripTrailingZeros().scale() > 18)) {
            throw new IllegalArgumentException("Borne temporelle invalide.");
        }
    }

    private static Long missing(ExecutionView execution, BigDecimal from, BigDecimal to, long available) {
        int interval = execution.configuration().intervalleSecondes();
        int planned = execution.configuration().dureeSecondes() / interval;
        // Hors FINISHED, seuls les créneaux atteints sont évaluables.
        long reached = execution.etat().etat() == EtatExecution.FINISHED
                ? planned : Math.min(planned, execution.etat().positionCourante());
        var cadence = BigDecimal.valueOf(interval);
        long first = Math.max(1, from.divide(cadence, 0, RoundingMode.CEILING).longValueExact());
        long last = Math.min(reached, to.divide(cadence, 0, RoundingMode.FLOOR).longValueExact());
        long expected = Math.max(0, last - first + 1);
        return available <= expected ? expected - available : null;
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Accès à cette séance ou à cette exécution refusé.");
    }

    public record Point(BigDecimal elapsedSeconds, BigDecimal bpm) { }

    public record Row(int indexMesure, BigDecimal elapsedSeconds, BigDecimal bpm, String qualite,
                      Long csvLineNumber) { }

    public record Result(long seanceId, Long executionId, String nomFichier, SourceType source,
                         BigDecimal dureeSecondes, BigDecimal debut, BigDecimal fin, long disponibles,
                         Long manquantes, List<Point> courbe, List<Row> content, int page, int size, boolean hasNext) { }
}
