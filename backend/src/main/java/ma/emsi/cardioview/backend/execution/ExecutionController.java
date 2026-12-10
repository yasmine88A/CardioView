package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.auth.SecurityResponses;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.iot.IotGateway;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;

@RestController
@RequestMapping("/executions")
public class ExecutionController {
    private final ExecutionService executions;
    private final ExecutionPilotage pilotage;

    public ExecutionController(ExecutionService executions, ExecutionPilotage pilotage) {
        this.executions = executions;
        this.pilotage = pilotage;
    }

    @GetMapping
    public ResponseEntity<ExecutionService.ExecutionPage> list(
            @RequestParam(required = false) SourceType source,
            @RequestParam(required = false) Long seanceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(executions.list(source, seanceId, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ExecutionView> read(@PathVariable Long id) {
        requirePositiveId(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(executions.read(id));
    }

    @GetMapping("/{id}/mesures")
    public ResponseEntity<ExecutionMeasurements> measurements(@PathVariable long id,
            @RequestParam(defaultValue = "0") int afterPosition, @RequestParam(defaultValue = "250") int limit) {
        requirePositiveId(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(executions.readMeasurements(id, afterPosition, limit));
    }

    @PostMapping("/{id}/{action:demarrer|pause|reprendre|arreter}")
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

    @ExceptionHandler(ExecutionPilotage.SchedulingUnavailable.class)
    ResponseEntity<SecurityResponses.Error> unavailable(ExecutionPilotage.SchedulingUnavailable error) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .body(new SecurityResponses.Error(error.code(), "La planification de cette exécution est indisponible."));
    }

    @ExceptionHandler(IotGateway.Unavailable.class)
    ResponseEntity<SecurityResponses.Error> iotUnavailable(IotGateway.Unavailable error) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .body(new SecurityResponses.Error("IOT_UNAVAILABLE", error.getMessage()));
    }

    private static void requirePositiveId(long id) {
        if (id <= 0) {
            throw new IllegalArgumentException("Identifiant d'exécution invalide.");
        }
    }
}
