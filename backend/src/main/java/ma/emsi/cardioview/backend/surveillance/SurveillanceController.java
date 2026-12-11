package ma.emsi.cardioview.backend.surveillance;

import ma.emsi.cardioview.backend.execution.ExecutionService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@EnableConfigurationProperties(BpmRules.class)
public class SurveillanceController {
    private final ExecutionService executions;
    private final BpmRules rules;

    SurveillanceController(ExecutionService executions, BpmRules rules) {
        this.executions = executions;
        this.rules = rules;
    }

    @GetMapping("/executions/{id}/surveillance")
    public ResponseEntity<SurveillanceResult> read(@PathVariable long id) {
        if (id <= 0) throw new IllegalArgumentException("Identifiant d'exécution invalide.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(rules.evaluate(executions.readSurveillanceWindow(id)));
    }
}
