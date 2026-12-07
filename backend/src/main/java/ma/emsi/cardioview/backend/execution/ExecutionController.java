package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.auth.SecurityResponses;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;

@RestController
@RequestMapping("/executions/{id}")
public class ExecutionController {
    private final ExecutionService executions;
    private final SimulationPilotage pilotage;

    public ExecutionController(ExecutionService executions, SimulationPilotage pilotage) {
        this.executions = executions;
        this.pilotage = pilotage;
    }

    @GetMapping
    public ResponseEntity<ExecutionView> read(@PathVariable Long id) {
        requirePositiveId(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(executions.read(id));
    }

    @PostMapping("/{action:demarrer|pause|reprendre|arreter}")
    public ResponseEntity<ExecutionView> command(@PathVariable Long id, @PathVariable String action) {
        requirePositiveId(id);
        var command = ExecutionCommand.valueOf(action.toUpperCase(Locale.ROOT));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pilotage.command(id, command));
    }

    @ExceptionHandler(ExecutionConflict.class)
    ResponseEntity<SecurityResponses.Error> conflict(ExecutionConflict error) {
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore())
                .body(new SecurityResponses.Error(error.code(), error.getMessage()));
    }

    @ExceptionHandler(RejectedExecutionException.class)
    ResponseEntity<SecurityResponses.Error> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .body(new SecurityResponses.Error("SIMULATION_UNAVAILABLE",
                        "La planification de cette simulation est indisponible."));
    }

    private static void requirePositiveId(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Identifiant d'exécution invalide.");
        }
    }
}
