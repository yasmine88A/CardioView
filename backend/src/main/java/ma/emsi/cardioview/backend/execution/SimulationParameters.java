package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.ScenarioSimulation;
import java.math.BigDecimal;

/** Paramètres à conserver ; validation réutilisée de ConfigurationSimulation. */
public record SimulationParameters(int dureeSecondes, int intervalleSecondes,
                                   ScenarioSimulation scenario, BigDecimal bpmInitial, Long graine) {
}
