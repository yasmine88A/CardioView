package ma.emsi.cardioview.backend.csv;

import java.util.List;

/** Sépare le bilan destiné à l'affichage des données utilisables par un futur import. */
public record CsvValidationResult(CsvValidationReport report, List<ValidatedCsvRow> acceptedRows) {
    public CsvValidationResult {
        acceptedRows = List.copyOf(acceptedRows);
        if (!report.canProceed() && !acceptedRows.isEmpty()) {
            throw new IllegalArgumentException("Aucune donnée utilisable pour un fichier bloqué.");
        }
    }
}
