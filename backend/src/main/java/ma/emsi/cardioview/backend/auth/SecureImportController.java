package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.importation.CsvImportReceipt;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;

/** Adaptateur minimal pour exercer les permissions sur le service C3-07. */
@RestController
@RequestMapping("/seances")
public class SecureImportController {
    private final AuthorizedImportService service;
    public SecureImportController(AuthorizedImportService service) { this.service = service; }
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<CsvImportReceipt> importCsv(@RequestParam("file") MultipartFile file,
                                                     @RequestParam(required = false) String sourceReference) throws IOException {
        try (var input = file.getInputStream()) {
            var receipt = service.importCsv(input, file.getOriginalFilename(), sourceReference);
            var status = switch (receipt.status()) {
                case IMPORTED -> HttpStatus.CREATED;
                case ALREADY_IMPORTED -> HttpStatus.OK;
                case REJECTED -> HttpStatus.UNPROCESSABLE_ENTITY;
            };
            return ResponseEntity.status(status).body(receipt);
        }
    }
    @GetMapping("/{id}/bilan-import")
    public CsvImportReceipt bilan(@PathVariable Long id) { return service.bilan(id); }
}
