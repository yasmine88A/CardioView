package ma.emsi.cardioview.iot.simulation;

import java.math.BigDecimal;

/** Paramètres compatibles avec la configuration de simulation du backend. */
public record SimulationParameters(int dureeSecondes, int intervalleSecondes,
                                   Scenario scenario, BigDecimal bpmInitial, Long graine) {
    public enum Scenario {
        STABLE, HAUSSE, BAISSE
    }

    public SimulationParameters {
        if (dureeSecondes <= 0 || intervalleSecondes <= 0) {
            throw new IllegalArgumentException("La durée et l'intervalle doivent être strictement positifs.");
        }
        if (scenario == null) {
            throw new IllegalArgumentException("Le scénario est obligatoire.");
        }
        if (bpmInitial == null || bpmInitial.signum() <= 0) {
            throw new IllegalArgumentException("Le BPM initial doit être strictement positif.");
        }
    }
}
