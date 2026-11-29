package ma.emsi.cardioview.backend.csv;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static ma.emsi.cardioview.backend.csv.CsvIssue.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvValidationServiceTest {
    private final CsvValidationService service = new CsvValidationService();

    private CsvValidationResult validate(String csv) {
        CsvValidationResult result = service.validate(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        assertThat(result.report().rowsRead()).isEqualTo(result.report().rowsAccepted() + result.report().rowsRejected());
        if (!result.report().canProceed()) {
            assertThat(result.acceptedRows()).isEmpty();
        }
        return result;
    }

    private List<CsvIssue.Code> reasons(CsvValidationResult result, int index) {
        return result.report().rejectedRows().get(index).reasons().stream().map(CsvIssue::code).toList();
    }

    @Test
    void acceptsActualHeaderAndUsesHrRatherThanPulse() {
        var result = validate("Time [s], HR, PULSE, RESP, SpO2\n0,94,7,25,97\n1,92,8,25,97\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().allRowsRead()).isTrue();
        assertThat(result.report().rowsRead()).isEqualTo(2);
        assertThat(result.report().rowsAccepted()).isEqualTo(2);
        assertThat(result.report().rowsRejected()).isZero();
        assertThat(result.acceptedRows()).extracting(ValidatedCsvRow::bpm)
                .containsExactly(new BigDecimal("94"), new BigDecimal("92"));
        assertThat(result.report().warnings()).isEmpty();
    }

    @Test
    void acceptsBomCrLfAndQuotedNumericFields() {
        var result = validate("\uFEFF\"Time [s]\",\" HR \"\r\n\"0\",\"94\"\r\n\"1\",\" 95 \"\r\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().columns()).containsExactly("Time [s]", "HR");
        assertThat(result.report().rowsAccepted()).isEqualTo(2);
    }

    @Test
    void acceptsExtraColumnsAndQuotedCommasEscapedQuotesAndNewlines() {
        var result = validate("Time [s],HR,note\n0,94,\"a, b\"\n1,95,\"line\nnext \"\"quoted\"\"\"\n2,96,end\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.acceptedRows()).extracting(ValidatedCsvRow::line).containsExactly(2L, 3L, 5L);
        assertThat(result.acceptedRows()).extracting(ValidatedCsvRow::sourceIndex).containsExactly(0L, 1L, 2L);
    }

    @Test
    void neverSubstitutesPulseOrPrForHr() {
        for (String name : List.of("PULSE", "PR", "HR_other")) {
            var result = validate("Time [s]," + name + "\n0,90\n1,91\n");
            assertThat(result.report().canProceed()).isFalse();
            assertThat(result.report().allRowsRead()).isTrue();
            assertThat(result.report().rowsRead()).isEqualTo(2);
            assertThat(result.report().rowsAccepted()).isZero();
            assertThat(result.report().rowsRejected()).isEqualTo(2);
            assertThat(result.report().blockingErrors()).anyMatch(error -> error.code() == MISSING_COLUMN && "HR".equals(error.column()));
        }
    }

    @Test
    void blocksMissingTimeColumn() {
        var result = validate("HR,PULSE\n94,93\n");
        assertThat(result.report().blockingErrors()).anyMatch(error -> error.code() == MISSING_COLUMN && "Time [s]".equals(error.column()));
        assertThat(reasons(result, 0)).containsExactly(INVALID_HEADER);
    }

    @Test
    void blocksDuplicateHeaderAfterTrimming() {
        var result = validate("Time [s],HR, HR \n0,94,93\n");
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(DUPLICATE_COLUMN);
        assertThat(result.report().canProceed()).isFalse();
    }

    @Test
    void blocksUnnamedColumnEvenIfRequiredColumnsExist() {
        var result = validate("Time [s],HR,\n0,94,93\n");
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(EMPTY_COLUMN_NAME);
    }

    @Test
    void blocksWrongDelimiterWithoutGuessingColumns() {
        var result = validate("Time [s];HR\n0;94\n");
        assertThat(result.report().canProceed()).isFalse();
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(MISSING_COLUMN);
    }

    @Test
    void rejectsMissingMarkersWithoutImputation() {
        var result = validate("Time [s],HR\n0,94\n1,\n2,NaN\n3,N/A\n4,NA\n5,null\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().rowsRead()).isEqualTo(6);
        assertThat(result.report().rowsAccepted()).isEqualTo(1);
        assertThat(result.report().rowsRejected()).isEqualTo(5);
        assertThat(result.acceptedRows()).hasSize(1);
        assertThat(result.report().rejectedRows()).allSatisfy(row -> {
            assertThat(row.reasons()).extracting(CsvIssue::code).containsExactly(MISSING_VALUE);
            assertThat(row.reasons().getFirst().column()).isEqualTo("HR");
        });
    }

    @Test
    void countsOneRejectedRowWhenBothValuesAreMissing() {
        var result = validate("Time [s],HR\n0,94\n,\n");
        assertThat(result.report().rowsRejected()).isEqualTo(1);
        assertThat(reasons(result, 0)).containsExactly(MISSING_VALUE, MISSING_VALUE);
        assertThat(result.report().rejectedRows().getFirst().line()).isEqualTo(3);
    }

    @Test
    void distinguishesNonNumericAndNonFiniteValues() {
        var result = validate("Time [s],HR\n0,94\n1,abc\n2,Infinity\n3,-Inf\n4,-NaN\nfoo,90\n");
        assertThat(result.report().rowsRejected()).isEqualTo(5);
        assertThat(reasons(result, 0)).containsExactly(NON_NUMERIC_VALUE);
        assertThat(reasons(result, 1)).containsExactly(NON_FINITE_VALUE);
        assertThat(reasons(result, 2)).containsExactly(NON_FINITE_VALUE);
        assertThat(reasons(result, 3)).containsExactly(NON_FINITE_VALUE);
        assertThat(reasons(result, 4)).containsExactly(NON_NUMERIC_VALUE);
    }

    @Test
    void rejectsOutOfRepresentationRangeInsteadOfWritingInfinityOrZero() {
        var result = validate("Time [s],HR\n0,94\n1,1e9999\n2,1e-9999\n3," + "1".repeat(129) + "\n");
        assertThat(result.report().rowsRejected()).isEqualTo(3);
        assertThat(result.report().rejectedRows()).allSatisfy(row ->
                assertThat(row.reasons()).extracting(CsvIssue::code).containsExactly(NUMERIC_OUT_OF_RANGE));
    }

    @Test
    void acceptsScientificNotationAndDoesNotUseClinicalUpperThresholds() {
        var result = validate("Time [s],HR\n0,9.4e1\n1,10000\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().rowsAccepted()).isEqualTo(2);
    }

    @Test
    void rejectsNegativeTimeAndNonPositiveHr() {
        var result = validate("Time [s],HR\n-1,94\n0,0\n1,-2\n2,95\n");
        assertThat(result.report().rowsAccepted()).isEqualTo(1);
        assertThat(result.report().rowsRejected()).isEqualTo(3);
        assertThat(reasons(result, 0)).containsExactly(NEGATIVE_TIME);
        assertThat(reasons(result, 1)).containsExactly(NON_POSITIVE_HR);
        assertThat(reasons(result, 2)).containsExactly(NON_POSITIVE_HR);
    }

    @Test
    void rejectsDuplicateInstantsIndependentOfDecimalSpelling() {
        var result = validate("Time [s],HR\n0,94\n1,95\n1.00,96\n1e0,97\n2,98\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().rowsAccepted()).isEqualTo(3);
        assertThat(result.report().rowsRejected()).isEqualTo(2);
        assertThat(reasons(result, 0)).containsExactly(DUPLICATE_TIME);
        assertThat(result.report().rejectedRows().getFirst().reasons().getFirst().relatedLine()).isEqualTo(3);
    }

    @Test
    void repeatedBpmAtDifferentTimesAreNotDuplicates() {
        var result = validate("Time [s],HR\n0,94\n1,94\n2,94\n");
        assertThat(result.report().rowsAccepted()).isEqualTo(3);
        assertThat(result.report().rowsRejected()).isZero();
    }

    @Test
    void backwardsTimeBlocksEntireFileAndDiscardsUsableData() {
        var result = validate("Time [s],HR\n0,94\n2,95\n1,96\n3,97\n");
        assertThat(result.report().canProceed()).isFalse();
        assertThat(result.report().allRowsRead()).isTrue();
        assertThat(result.report().rowsAccepted()).isEqualTo(3);
        assertThat(result.report().rowsRejected()).isEqualTo(1);
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(BACKWARDS_TIME);
        assertThat(result.acceptedRows()).isEmpty();
    }

    @Test
    void invalidRowDoesNotHideALaterBackwardsTime() {
        var result = validate("Time [s],HR\n2,94\ninvalid,95\n1,96\n");
        assertThat(result.report().canProceed()).isFalse();
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(BACKWARDS_TIME);
    }

    @Test
    void checksTimestampsEvenWhenHrIsMissing() {
        var result = validate("Time [s],HR\n0,\n0,94\n1,95\n");
        assertThat(result.report().rowsAccepted()).isEqualTo(1);
        assertThat(result.report().rowsRejected()).isEqualTo(2);
        assertThat(reasons(result, 1)).containsExactly(DUPLICATE_TIME);
    }

    @Test
    void gapsAreWarningsWithoutSyntheticMeasurements() {
        var result = validate("Time [s],HR\n0,94\n1,95\n4,96\n");
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().warnings()).extracting(CsvIssue::code).containsExactly(TIME_GAP);
        assertThat(result.acceptedRows()).hasSize(3);
        assertThat(result.acceptedRows().getLast().elapsedSeconds()).isEqualByComparingTo("4");
    }

    @Test
    void irregularPositiveStepsAreWarningsNotRoundedTimes() {
        var result = validate("Time [s],HR\n0,94\n0.1,95\n0.2,96\n");
        assertThat(result.report().warnings()).extracting(CsvIssue::code)
                .containsExactly(IRREGULAR_INTERVAL, IRREGULAR_INTERVAL);
        assertThat(result.acceptedRows().getLast().elapsedSeconds()).isEqualByComparingTo("0.2");
    }

    @Test
    void wrongColumnCountsAndBlankDataLinesAreCountedAndRejected() {
        var result = validate("Time [s],HR\n0,94\n1\n\n2,95,extra\n3,96\n");
        assertThat(result.report().rowsRead()).isEqualTo(5);
        assertThat(result.report().rowsAccepted()).isEqualTo(2);
        assertThat(result.report().rowsRejected()).isEqualTo(3);
        assertThat(result.report().rejectedRows()).extracting(RejectedCsvRow::line).containsExactly(3L, 4L, 5L);
    }

    @Test
    void emptyFileHeaderOnlyAndNoAcceptableRowsAreBlocked() {
        assertThat(validate("").report().blockingErrors()).extracting(CsvIssue::code).containsExactly(EMPTY_FILE);
        assertThat(validate("\uFEFF").report().blockingErrors()).extracting(CsvIssue::code).containsExactly(EMPTY_FILE);
        assertThat(validate("Time [s],HR\n").report().blockingErrors()).extracting(CsvIssue::code).containsExactly(NO_DATA_ROWS);
        var none = validate("Time [s],HR\n0,\n1,abc\n");
        assertThat(none.report().blockingErrors()).extracting(CsvIssue::code).containsExactly(NO_ACCEPTABLE_ROWS);
        assertThat(none.report().rowsRejected()).isEqualTo(2);
    }

    @Test
    void unclosedQuoteBlocksWholeFileAndMarksCountsIncomplete() {
        var result = validate("Time [s],HR\n0,94\n1,\"unfinished\n");
        assertThat(result.report().canProceed()).isFalse();
        assertThat(result.report().allRowsRead()).isFalse();
        assertThat(result.report().rowsRead()).isEqualTo(1);
        assertThat(result.report().rowsAccepted()).isEqualTo(1);
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(MALFORMED_CSV);
        assertThat(result.acceptedRows()).isEmpty();
    }

    @Test
    void trailingJunkAfterQuotedFieldIsBlocking() {
        var result = validate("Time [s],HR\n0,\"94\"junk\n");
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(MALFORMED_CSV);
    }

    @Test
    void invalidUtf8IsNotSilentlyReplaced() {
        var result = service.validate(new ByteArrayInputStream(new byte[]{(byte) 0xC3, (byte) 0x28}));
        assertThat(result.report().canProceed()).isFalse();
        assertThat(result.report().allRowsRead()).isFalse();
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(INVALID_ENCODING);
    }

    @Test
    void interruptedInputProducesBlockingReadError() {
        var result = service.validate(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("constructed read failure");
            }
        });
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).containsExactly(READ_ERROR);
        assertThat(result.report().allRowsRead()).isFalse();
    }

    @Test
    void byteLimitAcceptsExactSizeAndBlocksOneByteMore() {
        byte[] csv = "Time [s],HR\n0,94\n".getBytes(StandardCharsets.UTF_8);
        assertThat(new CsvValidationService(csv.length, 10).validate(new ByteArrayInputStream(csv)).report().canProceed()).isTrue();
        var result = new CsvValidationService(csv.length - 1, 10).validate(new ByteArrayInputStream(csv));
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(FILE_TOO_LARGE);
        assertThat(result.report().allRowsRead()).isFalse();
        assertThat(result.acceptedRows()).isEmpty();
    }

    @Test
    void rowLimitDoesNotSilentlyTruncateOrReleasePartialData() {
        var result = new CsvValidationService(1024, 2).validate(new ByteArrayInputStream(
                "Time [s],HR\n0,94\n1,95\n2,96\n3,97\n".getBytes(StandardCharsets.UTF_8)));
        assertThat(result.report().rowsRead()).isEqualTo(3);
        assertThat(result.report().rowsAccepted()).isEqualTo(2);
        assertThat(result.report().rowsRejected()).isEqualTo(1);
        assertThat(result.report().allRowsRead()).isFalse();
        assertThat(result.report().blockingErrors()).extracting(CsvIssue::code).contains(TOO_MANY_ROWS);
        assertThat(result.acceptedRows()).isEmpty();
    }

    @Test
    void sourceIsClosedAndServiceDoesNotRetainStateAcrossFiles() {
        boolean[] closed = {false};
        service.validate(new ByteArrayInputStream("Time [s],HR\n0,94\n".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
                closed[0] = true;
                super.close();
            }
        });
        assertThat(closed[0]).isTrue();
        validate("wrong,columns\n0,94\n");
        var valid = validate("Time [s],HR\n0,94\n");
        assertThat(valid.report().canProceed()).isTrue();
        assertThat(valid.report().rowsAccepted()).isEqualTo(1);
    }

    @Test
    void outputCollectionsAreImmutable() {
        var result = validate("Time [s],HR\n0,94\n1,\n");
        assertThatThrownBy(() -> result.acceptedRows().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.report().rejectedRows().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.report().rejectedRows().getFirst().reasons().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
