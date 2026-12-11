package ma.emsi.cardioview.backend.analysis;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AnalysisController {
    private final ExecutionAnalysis analysis;

    AnalysisController(ExecutionAnalysis analysis) {
        this.analysis = analysis;
    }

    @PostMapping("/executions/{id}/analyses")
    public ResponseEntity<AnalysisResponse> calculate(@PathVariable long id) {
        if (id <= 0) throw new IllegalArgumentException("Identifiant d'exécution invalide.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analysis.run(id));
    }
}
