package ma.emsi.cardioview.backend.csv;

import org.apache.commons.csv.CSVException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import static ma.emsi.cardioview.backend.csv.CsvIssue.Code.*;

/** C3-06 : aucun repository, aucun accès à une base, aucun état partagé entre fichiers. */
@Service
public class CsvValidationService {
    public static final long DEFAULT_MAX_BYTES = 10L * 1024 * 1024;
    public static final int DEFAULT_MAX_ROWS = 100_000;
    private static final String TIME = "Time [s]";
    private static final String HR = "HR";
    private static final Set<String> MISSING = Set.of("", "nan", "na", "n/a", "null");
    private static final Set<String> NON_FINITE = Set.of(
            "inf", "+inf", "-inf", "infinity", "+infinity", "-infinity", "snan", "+snan", "-snan", "+nan", "-nan");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final CSVFormat FORMAT = CSVFormat.RFC4180.builder()
            .setIgnoreEmptyLines(false).setLenientEof(false).setTrailingData(false).get();
    private final long maxBytes;
    private final int maxRows;

    public CsvValidationService() {
        this(DEFAULT_MAX_BYTES, DEFAULT_MAX_ROWS);
    }

    CsvValidationService(long maxBytes, int maxRows) {
        if (maxBytes < 1 || maxRows < 1) {
            throw new IllegalArgumentException("Les limites de lecture doivent être positives.");
        }
        this.maxBytes = maxBytes;
        this.maxRows = maxRows;
    }

    /** Lecture unique du flux fourni ; le flux est fermé à la fin, même en cas d'erreur. */
    public CsvValidationResult validate(InputStream input) {
        Objects.requireNonNull(input, "Le flux CSV est obligatoire.");
        State state = new State();
        long currentLine = 1;
        try (PushbackReader reader = utf8Reader(input);
             CSVParser parser = FORMAT.parse(reader)) {
            Iterator<CSVRecord> records = parser.iterator();
            if (!records.hasNext()) {
                state.errors.add(issue(EMPTY_FILE, null, null, "Le fichier CSV est vide."));
                state.complete = true;
                return state.finish();
            }
            CSVRecord header = records.next();
            state.columns = header.stream().map(String::strip).toList();
            validateHeader(state);
            boolean usableHeader = state.errors.isEmpty();
            int timeIndex = state.columns.indexOf(TIME);
            int hrIndex = state.columns.indexOf(HR);
            while (true) {
                currentLine = parser.getCurrentLineNumber() + 1;
                if (!records.hasNext()) {
                    break;
                }
                CSVRecord row = records.next();
                state.read++;
                if (state.read > maxRows) {
                    CsvIssue error = issue(TOO_MANY_ROWS, currentLine, null,
                            "Le fichier dépasse la limite de " + maxRows + " lignes de données.");
                    state.errors.add(error);
                    state.reject(currentLine, List.of(error));
                    return state.finish();
                }
                if (!usableHeader) {
                    state.reject(currentLine, List.of(issue(INVALID_HEADER, currentLine, null,
                            "La ligne ne peut pas être interprétée : l'en-tête est invalide.")));
                } else {
                    validateRow(row, currentLine, timeIndex, hrIndex, state);
                }
            }
            state.complete = true;
        } catch (IOException | UncheckedIOException error) {
            Throwable cause = error;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            CsvIssue.Code code;
            String message;
            if (cause instanceof SizeLimitException) {
                code = FILE_TOO_LARGE;
                message = "Le fichier dépasse la limite de " + maxBytes + " octets.";
            } else if (cause instanceof CharacterCodingException) {
                code = INVALID_ENCODING;
                message = "Le fichier n'est pas un texte UTF-8 valide.";
            } else if (cause instanceof CSVException) {
                code = MALFORMED_CSV;
                message = "La syntaxe CSV est invalide (guillemets ou champs mal formés).";
            } else {
                code = READ_ERROR;
                message = "La lecture du fichier CSV a été interrompue.";
            }
            state.errors.add(issue(code, currentLine, null, message));
            state.complete = false;
        }
        if (state.complete && state.errors.isEmpty()) {
            if (state.read == 0) {
                state.errors.add(issue(NO_DATA_ROWS, null, null, "Le fichier ne contient aucune ligne de données."));
            } else if (state.accepted.isEmpty()) {
                state.errors.add(issue(NO_ACCEPTABLE_ROWS, null, null, "Aucune ligne de données n'est utilisable."));
            }
        }
        addTimeWarnings(state);
        return state.finish();
    }

    private PushbackReader utf8Reader(InputStream input) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        PushbackReader reader = new PushbackReader(new InputStreamReader(new LimitedInputStream(input, maxBytes), decoder), 1);
        try {
            int first = reader.read();
            if (first != -1 && first != '\uFEFF') {
                reader.unread(first);
            }
            return reader;
        } catch (IOException error) {
            reader.close();
            throw error;
        }
    }

    private static void validateHeader(State state) {
        Set<String> seen = new HashSet<>();
        for (String column : state.columns) {
            if (column.isEmpty()) {
                state.errors.add(issue(EMPTY_COLUMN_NAME, 1L, null, "Une colonne n'a pas de nom."));
            } else if (!seen.add(column)) {
                state.errors.add(issue(DUPLICATE_COLUMN, 1L, column, "Le nom de colonne est présent plusieurs fois."));
            }
        }
        for (String required : List.of(TIME, HR)) {
            if (!state.columns.contains(required)) {
                state.errors.add(issue(MISSING_COLUMN, 1L, required, "La colonne obligatoire " + required + " est absente."));
            }
        }
    }

    private static void validateRow(CSVRecord row, long line, int timeIndex, int hrIndex, State state) {
        if (row.size() != state.columns.size()) {
            state.reject(line, List.of(issue(COLUMN_COUNT_MISMATCH, line, null,
                    "Nombre de colonnes incorrect : " + row.size() + " au lieu de " + state.columns.size() + ".")));
            return;
        }
        List<CsvIssue> reasons = new ArrayList<>();
        BigDecimal time = number(row.get(timeIndex), TIME, line, reasons);
        BigDecimal hr = number(row.get(hrIndex), HR, line, reasons);
        if (time != null && time.signum() < 0) {
            reasons.add(issue(NEGATIVE_TIME, line, TIME, "Le temps écoulé doit être positif ou nul."));
            time = null;
        }
        if (hr != null && hr.signum() <= 0) {
            reasons.add(issue(NON_POSITIVE_HR, line, HR, "La fréquence HR doit être strictement positive."));
        }
        if (time != null) {
            // Les timestamps numériques restent contrôlés même si HR est invalide.
            Long firstLine = state.times.putIfAbsent(time, line);
            if (firstLine != null) {
                reasons.add(new CsvIssue(DUPLICATE_TIME, line, TIME,
                        "Cet instant est déjà présent dans le fichier.", firstLine));
            }
            if (state.highestTime != null && time.compareTo(state.highestTime) < 0) {
                CsvIssue disorder = new CsvIssue(BACKWARDS_TIME, line, TIME,
                        "Le temps revient avant un instant déjà rencontré ; le fichier entier est bloqué.", state.highestTimeLine);
                reasons.add(disorder);
                state.errors.add(disorder);
            }
            if (state.highestTime == null || time.compareTo(state.highestTime) > 0) {
                state.highestTime = time;
                state.highestTimeLine = line;
            }
        }
        if (reasons.isEmpty()) {
            state.accepted.add(new ValidatedCsvRow(line, time, hr, state.read - 1));
        } else {
            state.reject(line, reasons);
        }
    }

    private static BigDecimal number(String raw, String column, long line, List<CsvIssue> reasons) {
        String value = raw.strip();
        String lower = value.toLowerCase(Locale.ROOT);
        if (MISSING.contains(lower)) {
            reasons.add(issue(MISSING_VALUE, line, column, "La valeur est absente (aucun remplacement automatique)."));
            return null;
        }
        if (NON_FINITE.contains(lower)) {
            reasons.add(issue(NON_FINITE_VALUE, line, column, "La valeur doit être un nombre fini."));
            return null;
        }
        if (value.length() > 128) {
            reasons.add(issue(NUMERIC_OUT_OF_RANGE, line, column, "La représentation numérique dépasse 128 caractères."));
            return null;
        }
        if (!DECIMAL.matcher(value).matches()) {
            reasons.add(issue(NON_NUMERIC_VALUE, line, column, "La valeur n'est pas un nombre décimal valide."));
            return null;
        }
        try {
            BigDecimal parsed = new BigDecimal(value);
            double asDouble = parsed.doubleValue();
            if (!Double.isFinite(asDouble) || (parsed.signum() != 0 && asDouble == 0)) {
                reasons.add(issue(NUMERIC_OUT_OF_RANGE, line, column, "Le nombre n'est pas représentable pour les mesures."));
                return null;
            }
            return parsed;
        } catch (NumberFormatException error) {
            reasons.add(issue(NUMERIC_OUT_OF_RANGE, line, column, "La représentation numérique est hors limites."));
            return null;
        }
    }

    private static void addTimeWarnings(State state) {
        BigDecimal previous = null;
        Long previousLine = null;
        for (var entry : state.times.entrySet()) {
            if (previous != null) {
                BigDecimal delta = entry.getKey().subtract(previous);
                if (delta.compareTo(BigDecimal.ONE) > 0) {
                    state.warnings.add(new CsvIssue(TIME_GAP, entry.getValue(), TIME,
                            "Écart de " + delta.toPlainString() + " secondes entre deux instants présents ; aucune mesure ajoutée.", previousLine));
                } else if (delta.compareTo(BigDecimal.ONE) < 0) {
                    state.warnings.add(new CsvIssue(IRREGULAR_INTERVAL, entry.getValue(), TIME,
                            "L'intervalle de " + delta.toPlainString() + " seconde diffère de la cadence BIDMC attendue de 1 seconde.", previousLine));
                }
            }
            previous = entry.getKey();
            previousLine = entry.getValue();
        }
    }

    private static CsvIssue issue(CsvIssue.Code code, Long line, String column, String message) {
        return new CsvIssue(code, line, column, message, null);
    }

    private static final class State {
        private List<String> columns = List.of();
        private final List<CsvIssue> errors = new ArrayList<>();
        private final List<CsvIssue> warnings = new ArrayList<>();
        private final List<RejectedCsvRow> rejected = new ArrayList<>();
        private final List<ValidatedCsvRow> accepted = new ArrayList<>();
        private final TreeMap<BigDecimal, Long> times = new TreeMap<>();
        private BigDecimal highestTime;
        private Long highestTimeLine;
        private long read;
        private boolean complete;

        private void reject(long line, List<CsvIssue> reasons) {
            rejected.add(new RejectedCsvRow(line, reasons));
        }

        private CsvValidationResult finish() {
            boolean canProceed = complete && errors.isEmpty() && !accepted.isEmpty();
            CsvValidationReport report = new CsvValidationReport(canProceed, complete, read, accepted.size(), rejected.size(),
                    columns, errors, rejected, warnings);
            return new CsvValidationResult(report, canProceed ? accepted : List.of());
        }
    }

    private static final class SizeLimitException extends IOException {
        private SizeLimitException() {
            super("CSV byte limit exceeded");
        }
    }

    /** Limite réellement les octets lus, même si la taille du flux est inconnue. */
    private static final class LimitedInputStream extends FilterInputStream {
        private final long limit;
        private long count;

        private LimitedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value != -1 && ++count > limit) {
                throw new SizeLimitException();
            }
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            int read = in.read(bytes, offset, (int) Math.min(length, limit - count + 1));
            if (read != -1 && (count += read) > limit) {
                throw new SizeLimitException();
            }
            return read;
        }
    }
}
