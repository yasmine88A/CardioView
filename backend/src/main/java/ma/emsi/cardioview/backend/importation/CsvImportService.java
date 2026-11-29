package ma.emsi.cardioview.backend.importation;

import ma.emsi.cardioview.backend.csv.CsvValidationService;
import org.springframework.stereotype.Service;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@Service
public class CsvImportService {
    private final CsvValidationService validator;
    private final ImportTransactionService transaction;

    public CsvImportService(CsvValidationService validator, ImportTransactionService transaction) {
        this.validator = validator;
        this.transaction = transaction;
    }

    /** creatorId obligatoire pour le futur appel authentifié ; aucune permission HTTP n'est ouverte ici. */
    public CsvImportReceipt importCsv(InputStream input, String filename, String sourceReference, Long creatorId) {
        if (creatorId == null) { throw new IllegalArgumentException("Le créateur est obligatoire."); }
        return validateAndImport(input, filename, sourceReference, creatorId);
    }

    /** Usage local explicite : identité technique inactive, aucun identifiant de connexion exposé. */
    public CsvImportReceipt importLocalCsv(InputStream input, String filename, String sourceReference) {
        return validateAndImport(input, filename, sourceReference, null);
    }

    private CsvImportReceipt validateAndImport(InputStream input, String filename, String reference, Long creatorId) {
        String safeName = basename(filename);
        if (reference != null && (reference.length() > 1024 || reference.chars().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("La référence source est invalide.");
        }
        ByteArrayOutputStream original = new ByteArrayOutputStream();
        InputStream recording = new FilterInputStream(input) {
            @Override public int read() throws IOException {
                int value = in.read();
                if (value != -1) { original.write(value); }
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = in.read(bytes, offset, length);
                if (count > 0) { original.write(bytes, offset, count); }
                return count;
            }
        };
        var validation = validator.validate(recording); // La limite C3-06 borne aussi la copie à 10 Mio + 1 octet.
        if (!validation.report().canProceed()) {
            return new CsvImportReceipt(CsvImportReceipt.Status.REJECTED, null, creatorId,
                    safeName, null, 0, validation.report());
        }
        byte[] content = original.toByteArray();
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 indisponible", error);
        }
        return transaction.persist(new ValidatedImport(safeName, reference, hash, content, validation), creatorId);
    }

    private static String basename(String filename) {
        if (filename == null) { throw new IllegalArgumentException("Nom de fichier obligatoire."); }
        String normalized = filename.replace('\\', '/');
        String result = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (result.isBlank() || result.length() > 255 || result.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Nom de fichier invalide.");
        }
        return result;
    }
}
