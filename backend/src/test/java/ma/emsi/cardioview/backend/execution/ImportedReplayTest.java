package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.Mesure;
import ma.emsi.cardioview.backend.persistence.MesureRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.*;

class ImportedReplayTest {
    @ParameterizedTest
    @CsvSource({"0,0", "0.0000000001,1", "0.125,125000000", "2.7500000009,2750000001",
            "9223372036.854775807,9223372036854775807"})
    void turnsDecimalTimesIntoDeadlinesWithoutSchedulingEarly(String seconds, long nanos) {
        assertThat(ImportedReplay.offsetNanos(new BigDecimal(seconds))).isEqualTo(nanos);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "9223372036.854775808"})
    void rejectsTimesOutsideTheSchedulerRange(String seconds) {
        assertThatExceptionOfType(ExecutionConflict.class)
                .isThrownBy(() -> ImportedReplay.offsetNanos(new BigDecimal(seconds)))
                .satisfies(error -> assertThat(error.code()).isEqualTo("REPLAY_TIMELINE_UNSUPPORTED"));
    }

    @Test
    void readsOnePointAheadAndCalculatesDeadlinesFromTheSavedPointOnRecovery() {
        var measures = mock(MesureRepository.class);
        var previous = point(18, "51.25");
        var next = point(20, "51.375");
        var last = point(22, "52.00");
        when(measures.findBySeanceIdOrderByElapsedSecondsAsc(7L, PageRequest.of(2, 1)))
                .thenReturn(List.of(previous));
        when(measures.findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(7L, new BigDecimal("51.25")))
                .thenReturn(Optional.of(next));
        when(measures.findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(7L, new BigDecimal("51.375")))
                .thenReturn(Optional.of(last));
        when(measures.findFirstBySeanceIdOrderByElapsedSecondsDesc(7L)).thenReturn(Optional.of(last));
        var timeline = new ImportedReplay(measures).open(7, 3);

        assertThat(timeline.nextOffsetNanos()).isEqualTo(125_000_000L);
        verify(measures, never()).findFirstBySeanceIdAndElapsedSecondsGreaterThanOrderByElapsedSecondsAsc(7L, new BigDecimal("51.375"));
        assertThat(timeline.advance()).isEqualTo(new ExecutionTimeline.Step(new ExecutionTimeline.Point(0, new BigDecimal("51.375"), new BigDecimal("77.5")), false));
        assertThat(timeline.nextOffsetNanos()).isEqualTo(750_000_000L);
        assertThat(timeline.advance()).isEqualTo(new ExecutionTimeline.Step(new ExecutionTimeline.Point(0, new BigDecimal("52.00"), new BigDecimal("77.5")), true));
    }

    @Test
    void reportsWhenTheSavedOrdinalCannotBeFound() {
        var replay = new ImportedReplay(mock(MesureRepository.class));
        assertThatExceptionOfType(ExecutionConflict.class).isThrownBy(() -> replay.open(7, 5))
                .satisfies(error -> assertThat(error.code()).isEqualTo("REPLAY_POSITION_UNAVAILABLE"));
    }

    private static Mesure point(long id, String time) {
        var row = mock(Mesure.class);
        when(row.getId()).thenReturn(id);
        when(row.getBpm()).thenReturn(new BigDecimal("77.5"));
        when(row.getElapsedSeconds()).thenReturn(new BigDecimal(time));
        return row;
    }
}
