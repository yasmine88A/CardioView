package ma.emsi.cardioview.backend.csv;

import java.math.BigDecimal;

/** Donnée temporaire en mémoire, sans entité JPA ni identifiant de séance. */
public record ValidatedCsvRow(long line, BigDecimal elapsedSeconds, BigDecimal bpm, long sourceIndex) {
}
