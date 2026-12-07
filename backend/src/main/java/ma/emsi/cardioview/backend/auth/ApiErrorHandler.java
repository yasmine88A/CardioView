package ma.emsi.cardioview.backend.auth;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class ApiErrorHandler {
    @ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<SecurityResponses.Error> invalidInput() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(new SecurityResponses.Error("INVALID_REQUEST", "Les paramètres fournis sont invalides."));
    }
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<SecurityResponses.Error> unsupportedMediaType() {
        return ResponseEntity.status(415).cacheControl(CacheControl.noStore()).body(
                new SecurityResponses.Error("UNSUPPORTED_MEDIA_TYPE", "Le format de requête n'est pas pris en charge."));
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
