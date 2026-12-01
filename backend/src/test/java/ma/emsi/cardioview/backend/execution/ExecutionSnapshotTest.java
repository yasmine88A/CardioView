package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.time.LocalDateTime;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;
import static org.assertj.core.api.Assertions.*;

class ExecutionSnapshotTest {
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 1, 1, 12, 0);
    static Stream<Arguments> inconsistentSnapshots() {
        return Stream.of(
                Arguments.of(null, 0, null, null),
                Arguments.of(EtatExecution.PREPARED, -1, null, null),
                Arguments.of(EtatExecution.PREPARED, 1, null, null),
                Arguments.of(EtatExecution.PREPARED, 0, TIME, null),
                Arguments.of(EtatExecution.PREPARED, 0, null, TIME),
                Arguments.of(EtatExecution.RUNNING, 0, null, null),
                Arguments.of(EtatExecution.RUNNING, 0, TIME, TIME),
                Arguments.of(EtatExecution.PAUSED, 0, null, null),
                Arguments.of(EtatExecution.STOPPED, 0, TIME, null),
                Arguments.of(EtatExecution.FINISHED, 0, null, TIME),
                Arguments.of(EtatExecution.FINISHED, 0, TIME, TIME.minusSeconds(1))
        );
    }
    @ParameterizedTest @MethodSource("inconsistentSnapshots")
    void rejectsInconsistentStatesPositionsAndDates(EtatExecution state, int position,
                                                   LocalDateTime start, LocalDateTime end) {
        assertThatThrownBy(() -> new ExecutionSnapshot(state, position, start, end))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void normalizesDatesToDatabaseMicrosecondsForReliableExpectedStateComparison() {
        var value = new ExecutionSnapshot(EtatExecution.FINISHED, 1,
                TIME.withNano(123456789), TIME.plusSeconds(1).withNano(987654321));
        assertThat(value.dateDebut().getNano()).isEqualTo(123456000);
        assertThat(value.dateFin().getNano()).isEqualTo(987654000);
    }
}
