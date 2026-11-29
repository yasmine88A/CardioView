package ma.emsi.cardioview.backend.importation;

import ma.emsi.cardioview.backend.csv.CsvValidationResult;

record ValidatedImport(String filename, String sourceReference, String sha256,
                       byte[] content, CsvValidationResult validation) {
    ValidatedImport {
        if (!validation.report().canProceed()
                || validation.acceptedRows().size() != validation.report().rowsAccepted()) {
            throw new IllegalArgumentException("Le résultat ne permet pas un import complet de ses candidates.");
        }
    }
}
