package ma.emsi.cardioview.backend.seance;

import ma.emsi.cardioview.backend.domain.SourceType;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class SeanceController {
    private final SeanceListService sessions;

    public SeanceController(SeanceListService sessions) {
        this.sessions = sessions;
    }

    @GetMapping("/seances")
    public ResponseEntity<SeanceListService.Result> list(
            @RequestParam(required = false) SourceType source,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sessions.list(source, page, size));
    }
}
