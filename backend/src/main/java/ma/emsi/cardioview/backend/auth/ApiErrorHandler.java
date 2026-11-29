package ma.emsi.cardioview.backend.auth;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ApiErrorHandler {
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<SecurityResponses.Error> invalidInput() {
        return ResponseEntity.badRequest().body(new SecurityResponses.Error("INVALID_REQUEST", "Les paramètres fournis sont invalides."));
    }
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<SecurityResponses.Error> missingFile() {
        return ResponseEntity.badRequest().body(new SecurityResponses.Error("MISSING_FILE", "Le fichier CSV est obligatoire."));
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<SecurityResponses.Error> tooLarge() {
        return ResponseEntity.status(413).body(new SecurityResponses.Error("FILE_TOO_LARGE", "Le fichier dépasse la limite de 10 Mio."));
    }
}
