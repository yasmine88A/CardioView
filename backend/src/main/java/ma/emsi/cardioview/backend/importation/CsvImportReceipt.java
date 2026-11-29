package ma.emsi.cardioview.backend.importation;

import ma.emsi.cardioview.backend.csv.CsvValidationReport;

public record CsvImportReceipt(Status status, Long seanceId, Long createurId, String fileName,
                               String sha256, long rowsInserted, CsvValidationReport validation) {
    public enum Status { IMPORTED, ALREADY_IMPORTED, REJECTED }
}
