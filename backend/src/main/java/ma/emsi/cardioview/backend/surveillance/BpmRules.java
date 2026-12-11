package ma.emsi.cardioview.backend.surveillance;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import ma.emsi.cardioview.backend.execution.ExecutionService.BpmObservation;
import ma.emsi.cardioview.backend.execution.ExecutionService.SurveillanceWindow;
import org.springframework.boot.context.properties.ConfigurationProperties;

import static ma.emsi.cardioview.backend.surveillance.SurveillanceResult.Reason.*;
import static ma.emsi.cardioview.backend.surveillance.SurveillanceResult.Status.*;

@ConfigurationProperties("cardioview.surveillance")
public record BpmRules(BigDecimal minBpm, BigDecimal maxBpm, BigDecimal variationBpm, BigDecimal maxIntervalSeconds) {
    public BpmRules {
        if (!positive(minBpm) || !positive(maxBpm) || minBpm.compareTo(maxBpm) >= 0
                || !positive(variationBpm) || !positive(maxIntervalSeconds)) {
            throw new IllegalArgumentException("Paramètres techniques de surveillance BPM invalides.");
        }
    }

    SurveillanceResult evaluate(SurveillanceWindow window) {
        var points = window.observations();
        var current = points.isEmpty() ? null : points.getLast();
        if (window.position() == 0) {
            return result(window, NON_EVALUABLE, null, List.of(AUCUNE_MESURE), null);
        }
        if (current == null || current.position() != window.position()) {
            return result(window, NON_EVALUABLE, null, List.of(MESURE_MANQUANTE), null);
        }
        if (!valid(current)) {
            return result(window, NON_EVALUABLE, null, List.of(MESURE_INVALIDE), null);
        }

        var alerts = new ArrayList<SurveillanceResult.Reason>();
        if (current.bpm().compareTo(minBpm) < 0) alerts.add(BPM_SOUS_LIMITE);
        if (current.bpm().compareTo(maxBpm) > 0) alerts.add(BPM_AU_DESSUS_LIMITE);

        var previous = points.size() < 2 ? null : points.get(points.size() - 2);
        var unavailable = comparisonUnavailable(previous, current);
        SurveillanceResult.Variation variation = null;
        if (unavailable == null) {
            var delta = current.bpm().subtract(previous.bpm()).abs();
            variation = new SurveillanceResult.Variation(previous.elapsedSeconds(), previous.bpm(), delta,
                    current.elapsedSeconds().subtract(previous.elapsedSeconds()));
            if (delta.compareTo(variationBpm) > 0) alerts.add(VARIATION_BRUSQUE);
        }
        if (!alerts.isEmpty()) {
            return result(window, ALERTE_POTENTIELLE, current, List.copyOf(alerts), variation);
        }
        if (unavailable != null) {
            return result(window, NON_EVALUABLE, current, List.of(unavailable), null);
        }
        return result(window, NORMAL, current, List.of(), variation);
    }

    private SurveillanceResult.Reason comparisonUnavailable(BpmObservation previous, BpmObservation current) {
        if (previous == null) return HISTORIQUE_INSUFFISANT;
        if (previous.position() != current.position() - 1 || previous.index() != current.index() - 1) {
            return HISTORIQUE_DISCONTINU;
        }
        if (!valid(previous) || previous.elapsedSeconds().compareTo(current.elapsedSeconds()) >= 0) {
            return HISTORIQUE_INVALIDE;
        }
        return current.elapsedSeconds().subtract(previous.elapsedSeconds()).compareTo(maxIntervalSeconds) > 0
                ? INTERVALLE_TROP_LONG : null;
    }

    private SurveillanceResult result(SurveillanceWindow window, SurveillanceResult.Status status,
                                      BpmObservation current, List<SurveillanceResult.Reason> reasons,
                                      SurveillanceResult.Variation variation) {
        return new SurveillanceResult(window.executionId(), window.seanceId(), window.source(), window.position(), status,
                current == null ? null : current.elapsedSeconds(), current == null ? null : current.bpm(),
                reasons, variation, this, true);
    }

    private static boolean valid(BpmObservation point) {
        return "VALIDATED".equals(point.quality()) && point.elapsedSeconds() != null
                && point.elapsedSeconds().signum() >= 0 && positive(point.bpm());
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }
}
