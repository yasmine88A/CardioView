package ma.emsi.cardioview.backend.history;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
public class HistoryController {
    private final HistoryService history;

    public HistoryController(HistoryService history) {
        this.history = history;
    }

    @GetMapping("/seances/{id}/historique")
    public ResponseEntity<HistoryService.Result> read(
            @PathVariable long id, @RequestParam(required = false) Long executionId,
            @RequestParam(required = false) BigDecimal debut, @RequestParam(required = false) BigDecimal fin,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(history.read(id, executionId, debut, fin, page, size));
    }
}
