package ma.emsi.cardioview.backend.analysis;

import ma.emsi.cardioview.backend.domain.ResultatModele;
import ma.emsi.cardioview.backend.domain.TypeModele;
import ma.emsi.cardioview.backend.execution.ExecutionService;
import ma.emsi.cardioview.backend.persistence.ExecutionRepository;
import ma.emsi.cardioview.backend.persistence.ResultatModeleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.ModelResult;
import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.Status;

@Service
class ExecutionAnalysis {
    private static final long MAX_JSON_SECOND = (1L << 53) - 1;
    private static final BigDecimal MAX_BPM = new BigDecimal("3.4028234663852886e38");

    private final ExecutionService executions;
    private final FastApiClient models;
    private final ExecutionRepository repository;
    private final ResultatModeleRepository results;
    private final TransactionTemplate transaction;

    ExecutionAnalysis(ExecutionService executions, FastApiClient models, ExecutionRepository repository,
                      ResultatModeleRepository results, TransactionTemplate transaction) {
        this.executions = executions;
        this.models = models;
        this.repository = repository;
        this.results = results;
        this.transaction = transaction;
    }

    public AnalysisResponse run(long id) {
        var history = executions.readAnalysisWindow(id); // Ownership and progress checked before using any BPM.
        if (history.points().isEmpty() || history.points().getLast().position() != history.position()) {
            return insufficient(history, "NO_CONFIRMED_MEASUREMENT");
        }

        var latest = history.points().getLast().elapsedSeconds();
        if (!wholeSecond(latest)) {
            return insufficient(history, "UNSUPPORTED_TIME_GRID");
        }
        long origin = latest.longValueExact();
        var first = BigDecimal.valueOf(origin - ExecutionService.ANALYSIS_WINDOW + 1);
        var points = new ArrayList<FastApiClient.Point>();
        long previous = -1;
        for (var point : history.points()) {
            var second = point.elapsedSeconds();
            if (second.compareTo(first) < 0) continue;
            if (!wholeSecond(second) || second.compareTo(latest) > 0 || second.longValueExact() <= previous) {
                return insufficient(history, "UNSUPPORTED_TIME_GRID");
            }
            if (point.bpm().signum() <= 0 || point.bpm().compareTo(MAX_BPM) > 0) {
                return insufficient(history, "UNSUPPORTED_BPM");
            }
            previous = second.longValueExact();
            points.add(new FastApiClient.Point(previous, point.bpm()));
        }

        var input = new FastApiClient.Input(origin, FastApiClient.HORIZON, points);
        var arima = models.predict(TypeModele.ARIMA, input);
        var xgboost = models.predict(TypeModele.XGBOOST, input);
        // Model calls run outside the transaction. Both statuses belong to the same logical instant.
        var referenceTime = history.startedAt().plusSeconds(origin);
        transaction.executeWithoutResult(status -> {
            var execution = repository.getReferenceById(id);
            results.saveAll(List.of(
                    new ResultatModele(execution, arima.model(), arima.version(), referenceTime,
                            FastApiClient.HORIZON, arima.bpm(), arima.trend(), arima.status().name()),
                    new ResultatModele(execution, xgboost.model(), xgboost.version(), referenceTime,
                            FastApiClient.HORIZON, xgboost.bpm(), xgboost.trend(), xgboost.status().name())));
        });
        return response(history, origin, arima, xgboost);
    }

    private static boolean wholeSecond(BigDecimal seconds) {
        return seconds.signum() >= 0 && seconds.stripTrailingZeros().scale() <= 0
                && seconds.compareTo(BigDecimal.valueOf(MAX_JSON_SECOND)) <= 0;
    }

    private static AnalysisResponse insufficient(ExecutionService.AnalysisWindow history, String reason) {
        return response(history, null, ModelResult.unavailable(TypeModele.ARIMA, Status.INSUFFICIENT_DATA, reason),
                ModelResult.unavailable(TypeModele.XGBOOST, Status.INSUFFICIENT_DATA, reason));
    }

    private static AnalysisResponse response(ExecutionService.AnalysisWindow window, Long origin,
                                             ModelResult arima, ModelResult xgboost) {
        return new AnalysisResponse(window.executionId(), window.seanceId(), window.source(), window.position(),
                origin, FastApiClient.HORIZON, arima, xgboost, true);
    }
}
