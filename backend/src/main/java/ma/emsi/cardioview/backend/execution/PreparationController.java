package ma.emsi.cardioview.backend.execution;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import ma.emsi.cardioview.backend.auth.SecurityResponses;
import ma.emsi.cardioview.backend.domain.ScenarioSimulation;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
public class PreparationController {
    private final ExecutionService executions;

    public PreparationController(ExecutionService executions) {
        this.executions = executions;
    }

    @PostMapping(value = "/simulations", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExecutionView> prepareSimulation(@RequestBody SimulationRequest request) {
        return created(executions.prepareSimulation(request.parameters()));
    }

    @PostMapping("/seances/{id}/executions")
    public ResponseEntity<ExecutionView> prepareImported(@PathVariable Long id) {
        if (id <= 0) throw new IllegalArgumentException("Identifiant de séance invalide.");
        return created(executions.prepareImportedExecution(id));
    }

    @ExceptionHandler(ExecutionService.IncompatibleSessionSource.class)
    ResponseEntity<SecurityResponses.Error> incompatibleSource() {
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
                .body(new SecurityResponses.Error("INCOMPATIBLE_SESSION_SOURCE",
                        "Cette route requiert une séance importée."));
    }

    private static ResponseEntity<ExecutionView> created(ExecutionView view) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(view);
    }

    public record SimulationRequest(JsonNode dureeSecondes, JsonNode intervalleSecondes, JsonNode scenario,
                                    BigDecimal bpmInitial, JsonNode graine) {
        SimulationParameters parameters() {
            if (dureeSecondes == null || !dureeSecondes.isIntegralNumber() || !dureeSecondes.canConvertToInt()
                    || intervalleSecondes == null || !intervalleSecondes.isIntegralNumber()
                    || !intervalleSecondes.canConvertToInt() || bpmInitial == null
                    || bpmInitial.precision() - (long) bpmInitial.scale() > 131072 || bpmInitial.scale() > 16383) {
                throw new IllegalArgumentException("Les paramètres numériques sont invalides.");
            }
            if (graine != null && !graine.isNull() && (!graine.isIntegralNumber() || !graine.canConvertToLong())) {
                throw new IllegalArgumentException("La graine doit être un entier sur 64 bits.");
            }
            Long seed = graine == null || graine.isNull() ? null : graine.longValue();
            if (scenario == null || !scenario.isTextual()) throw new IllegalArgumentException("Scénario invalide.");
            return new SimulationParameters(dureeSecondes.intValue(), intervalleSecondes.intValue(),
                    ScenarioSimulation.valueOf(scenario.textValue()), bpmInitial, seed);
        }

        @JsonAnySetter
        public void rejectUnknownField(String name, JsonNode value) {
            throw new IllegalArgumentException("Champ de simulation inconnu.");
        }
    }
}
