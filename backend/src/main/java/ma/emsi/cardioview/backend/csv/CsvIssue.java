package ma.emsi.cardioview.backend.csv;

/** Codes stables pour les futurs clients ; message lisible et ligne CSV physique. */
public record CsvIssue(Code code, Long line, String column, String message, Long relatedLine) {
    public enum Code {
        EMPTY_FILE, INVALID_ENCODING, MALFORMED_CSV, READ_ERROR,
        FILE_TOO_LARGE, TOO_MANY_ROWS, MISSING_COLUMN, EMPTY_COLUMN_NAME,
        DUPLICATE_COLUMN, INVALID_HEADER, NO_DATA_ROWS, NO_ACCEPTABLE_ROWS,
        COLUMN_COUNT_MISMATCH, MISSING_VALUE, NON_NUMERIC_VALUE, NON_FINITE_VALUE,
        NUMERIC_OUT_OF_RANGE, NEGATIVE_TIME, NON_POSITIVE_HR, DUPLICATE_TIME,
        BACKWARDS_TIME, TIME_GAP, IRREGULAR_INTERVAL
    }
}
