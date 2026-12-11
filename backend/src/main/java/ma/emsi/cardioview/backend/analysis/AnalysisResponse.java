package ma.emsi.cardioview.backend.analysis;

import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.domain.TypeModele;

import java.math.BigDecimal;

record AnalysisResponse(long executionId, long seanceId, SourceType source, int position,
                        Long forecastAt, int horizonSeconds, ModelResult arima, ModelResult xgboost,
                        boolean experimental) {
    enum Status { OK, INSUFFICIENT_DATA, MODEL_UNAVAILABLE, CALCULATION_ERROR, SERVICE_UNAVAILABLE, INVALID_RESPONSE }

    record ModelResult(TypeModele model, String version, Status status, String reason,
                       BigDecimal bpm, String trend) {
        static ModelResult unavailable(TypeModele model, Status status, String reason) {
            return new ModelResult(model, FastApiClient.version(model), status, reason, null, null);
        }
    }
}
