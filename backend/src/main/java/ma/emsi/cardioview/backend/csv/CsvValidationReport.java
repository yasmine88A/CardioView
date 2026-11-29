package ma.emsi.cardioview.backend.csv;

import java.util.List;

/**
 * rowsAccepted compte les candidates valides par ligne, jamais des insertions.
 * canProceed reste faux si une erreur globale bloque le fichier, même avec des candidates.
 * Si allRowsRead est faux, les compteurs ne couvrent que le préfixe effectivement examiné.
 */
public record CsvValidationReport(
        boolean canProceed,
        boolean allRowsRead,
        long rowsRead,
        long rowsAccepted,
        long rowsRejected,
        List<String> columns,
        List<CsvIssue> blockingErrors,
        List<RejectedCsvRow> rejectedRows,
        List<CsvIssue> warnings) {

    public CsvValidationReport {
        columns = List.copyOf(columns);
        blockingErrors = List.copyOf(blockingErrors);
        rejectedRows = List.copyOf(rejectedRows);
        warnings = List.copyOf(warnings);
        if (rowsAccepted < 0 || rowsRejected < 0 || rowsAccepted + rowsRejected != rowsRead
                || rowsRejected != rejectedRows.size()) {
            throw new IllegalArgumentException("Compteurs de validation incohérents.");
        }
        if (canProceed && (!allRowsRead || !blockingErrors.isEmpty() || rowsAccepted == 0)) {
            throw new IllegalArgumentException("Un fichier bloqué ne peut pas autoriser un import.");
        }
    }
}
