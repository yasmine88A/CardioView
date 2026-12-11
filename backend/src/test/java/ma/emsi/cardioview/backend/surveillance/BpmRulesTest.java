package ma.emsi.cardioview.backend.surveillance;

import java.math.BigDecimal;
import java.util.List;

import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.execution.ExecutionService.BpmObservation;
import ma.emsi.cardioview.backend.execution.ExecutionService.SurveillanceWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static ma.emsi.cardioview.backend.surveillance.SurveillanceResult.Reason.*;
import static ma.emsi.cardioview.backend.surveillance.SurveillanceResult.Status.*;
import static org.assertj.core.api.Assertions.*;

class BpmRulesTest {
    private final BpmRules rules = new BpmRules(n("70"), n("110"), n("20"), n("5"));

    @ParameterizedTest
    @CsvSource({"80,70", "90,110", "80,100", "88.3,89.4"})
    void inclusiveBoundariesAndVariationEqualToThresholdRemainNormal(String first, String second) {
        var result = rules.evaluate(window(2, point(1, "0", first), point(2, "5", second)));
        assertThat(result.status()).isEqualTo(NORMAL);
        assertThat(result.reasons()).isEmpty();
        assertThat(result.variation().intervalSeconds()).isEqualByComparingTo("5");
        assertThat(result.source()).isEqualTo(SourceType.IMPORTED);
        assertThat(result.experimental()).isTrue();
    }

    @Test
    void bothBoundsAreIndependentOfAvailabilityOfPreviousMeasurement() {
        var low = rules.evaluate(window(1, point(1, "1", "69.99")));
        var high = rules.evaluate(window(1, point(1, "1", "110.01")));
        assertThat(low.status()).isEqualTo(ALERTE_POTENTIELLE);
        assertThat(low.reasons()).containsExactly(BPM_SOUS_LIMITE);
        assertThat(high.status()).isEqualTo(ALERTE_POTENTIELLE);
        assertThat(high.reasons()).containsExactly(BPM_AU_DESSUS_LIMITE);
    }

    @Test
    void reportsAbsoluteVariationAndSimultaneousRulesOnce() {
        var down = rules.evaluate(window(2, point(1, "0", "85"), point(2, "0.125", "60")));
        var up = rules.evaluate(window(2, point(1, "0.5", "80"), point(2, "2", "102")));
        assertThat(down.status()).isEqualTo(ALERTE_POTENTIELLE);
        assertThat(down.reasons()).containsExactly(BPM_SOUS_LIMITE, VARIATION_BRUSQUE);
        assertThat(down.variation().differenceBpm()).isEqualByComparingTo("25");
        assertThat(up.reasons()).containsExactly(VARIATION_BRUSQUE);
        assertThat(up.variation().previousElapsedSeconds()).isEqualByComparingTo("0.5");
    }

    @Test
    void returnsToNormalWithoutKeepingPriorAlert() {
        var alert = rules.evaluate(window(2, point(1, "1", "85"), point(2, "2", "60")));
        var later = rules.evaluate(window(4, point(3, "3", "83"), point(4, "4", "84")));
        assertThat(alert.status()).isEqualTo(ALERTE_POTENTIELLE);
        assertThat(later.status()).isEqualTo(NORMAL);
        assertThat(later.reasons()).isEmpty();
    }

    @Test
    void distinguishesNoMeasurementMissingPositionAndShortHistory() {
        assertThat(rules.evaluate(window(0)).reasons()).containsExactly(AUCUNE_MESURE);
        var missing = rules.evaluate(window(2, point(1, "0", "85")));
        assertThat(missing.status()).isEqualTo(NON_EVALUABLE);
        assertThat(missing.bpm()).isNull();
        assertThat(missing.reasons()).containsExactly(MESURE_MANQUANTE);
        var shortHistory = rules.evaluate(window(1, point(1, "0", "85")));
        assertThat(shortHistory.reasons()).containsExactly(HISTORIQUE_INSUFFISANT);
        assertThat(shortHistory.bpm()).isEqualByComparingTo("85");
    }

    @Test
    void doesNotCompareAcrossGapsOrNonChronologicalData() {
        var gap = rules.evaluate(window(2, point(1, "0", "65"), point(2, "5.01", "100")));
        var future = rules.evaluate(window(2, point(1, "4", "48"), point(2, "3", "90")));
        var indexGap = rules.evaluate(window(2, point(1, "0", "65"),
                new BpmObservation(2, 3, n("2"), n("100"), "VALIDATED")));
        assertThat(gap.reasons()).containsExactly(INTERVALLE_TROP_LONG);
        assertThat(future.reasons()).containsExactly(HISTORIQUE_INVALIDE);
        assertThat(indexGap.reasons()).containsExactly(HISTORIQUE_DISCONTINU);
        assertThat(gap.variation()).isNull();
    }

    @Test
    void discardsInvalidMeasurementsAndQualityEvenIfTheirValuesExceedLimits() {
        var current = new BpmObservation(2, 1, n("1"), n("200"), "INVALID");
        assertThat(rules.evaluate(window(2, point(1, "0", "85"), current)).reasons())
                .containsExactly(MESURE_INVALIDE);
        var previous = new BpmObservation(1, 0, n("0"), null, "VALIDATED");
        assertThat(rules.evaluate(window(2, previous, point(2, "1", "80"))).reasons())
                .containsExactly(HISTORIQUE_INVALIDE);
        assertThat(rules.evaluate(window(1, point(1, "0", "0"))).bpm()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"0,110,20,5", "110,110,20,5", "120,110,20,5", "70,110,0,5", "70,110,20,-1"})
    void rejectsInconsistentConfiguration(String min, String max, String delta, String interval) {
        assertThatIllegalArgumentException().isThrownBy(() -> new BpmRules(n(min), n(max), n(delta), n(interval)));
    }

    private static SurveillanceWindow window(int position, BpmObservation... observations) {
        return new SurveillanceWindow(11, 8, SourceType.IMPORTED, position, List.of(observations));
    }

    private static BpmObservation point(int position, String second, String bpm) {
        return new BpmObservation(position, position - 1, n(second), n(bpm), "VALIDATED");
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }
}
