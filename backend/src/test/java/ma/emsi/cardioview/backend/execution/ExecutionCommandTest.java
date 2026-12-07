package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.domain.EtatExecution;
import ma.emsi.cardioview.backend.domain.ExecutionSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.stream.Stream;

import static ma.emsi.cardioview.backend.domain.EtatExecution.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class ExecutionCommandTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 7, 10, 0);
    private static final LocalDateTime NOW = START.plusSeconds(3);

    static Stream<Arguments> commandsFromEveryState() {
        return Arrays.stream(ExecutionCommand.values()).flatMap(command ->
                Arrays.stream(EtatExecution.values()).map(state -> Arguments.of(command, state)));
    }

    @ParameterizedTest
    @MethodSource("commandsFromEveryState")
    void checksTransitionMatrixAndPreservesPosition(ExecutionCommand command, EtatExecution from) {
        var current = new ExecutionSnapshot(from, from == PREPARED ? 0 : 2,
                from == PREPARED ? null : START, from == STOPPED || from == FINISHED ? NOW : null);
        EtatExecution expected = switch (command) {
            case DEMARRER -> from == PREPARED ? RUNNING : null;
            case PAUSE -> from == RUNNING ? PAUSED : null;
            case REPRENDRE -> from == PAUSED ? RUNNING : null;
            case ARRETER -> from == RUNNING || from == PAUSED ? STOPPED : null;
        };
        if (expected == null) {
            assertThatExceptionOfType(ExecutionConflict.class).isThrownBy(() -> command.apply(current, NOW))
                    .satisfies(error -> assertThat(error.code()).isEqualTo("INVALID_EXECUTION_TRANSITION"));
        } else {
            var next = command.apply(current, NOW);
            assertThat(next.etat()).isEqualTo(expected);
            assertThat(next.positionCourante()).isEqualTo(current.positionCourante());
            assertThat(next.dateDebut()).isEqualTo(from == PREPARED ? NOW : START);
            assertThat(next.dateFin()).isEqualTo(expected == STOPPED ? NOW : null);
        }
    }

    @Test
    void anEarlierWallClockDoesNotProduceAnInvalidEndTime() {
        var running = new ExecutionSnapshot(RUNNING, 1, START, null);
        var stopped = ExecutionCommand.ARRETER.apply(running, START.minusSeconds(10));
        assertThat(stopped.dateFin()).isEqualTo(START);
    }
}
