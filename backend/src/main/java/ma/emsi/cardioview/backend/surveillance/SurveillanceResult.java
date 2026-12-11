package ma.emsi.cardioview.backend.surveillance;

import ma.emsi.cardioview.backend.domain.SourceType;
import java.math.BigDecimal;
import java.util.List;

record SurveillanceResult(long executionId, long seanceId, SourceType source, int position, Status status,
                          BigDecimal elapsedSeconds, BigDecimal bpm, List<Reason> reasons,
                          Variation variation, BpmRules rules, boolean experimental) {
    enum Status { NORMAL, ALERTE_POTENTIELLE, NON_EVALUABLE }

    enum Reason {
        BPM_SOUS_LIMITE, BPM_AU_DESSUS_LIMITE, VARIATION_BRUSQUE, AUCUNE_MESURE,
        MESURE_MANQUANTE, MESURE_INVALIDE, HISTORIQUE_INSUFFISANT, HISTORIQUE_DISCONTINU,
        HISTORIQUE_INVALIDE, INTERVALLE_TROP_LONG
    }

    record Variation(BigDecimal previousElapsedSeconds, BigDecimal previousBpm,
                     BigDecimal differenceBpm, BigDecimal intervalSeconds) { }
}
