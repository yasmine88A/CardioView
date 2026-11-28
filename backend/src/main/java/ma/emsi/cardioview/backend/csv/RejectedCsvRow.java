package ma.emsi.cardioview.backend.csv;

import java.util.List;

/** Une ligne rejetée compte une seule fois, même si elle cumule plusieurs motifs. */
public record RejectedCsvRow(long line, List<CsvIssue> reasons) {
    public RejectedCsvRow {
        reasons = List.copyOf(reasons);
        if (reasons.isEmpty()) {
            throw new IllegalArgumentException("Une ligne rejetée doit avoir un motif.");
        }
    }
}
