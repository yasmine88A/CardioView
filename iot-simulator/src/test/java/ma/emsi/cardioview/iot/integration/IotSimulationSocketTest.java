package ma.emsi.cardioview.iot.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.simulation.IotProtocol;
import ma.emsi.cardioview.simulation.SimulationParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IotSimulationSocketTest {
    private static final SimulationParameters STABLE = new SimulationParameters(3, 2,
            SimulationParameters.Scenario.STABLE, new BigDecimal("78"), 42L);
    private final IotSimulationSocket wire = new IotSimulationSocket(new ObjectMapper());

    @Test
    void keepsEachExecutionIndependentAndCompletesBetweenTwoMeasurements() {
        var first = wire.apply(next(1, 1, 0, STABLE));
        var second = wire.apply(next(2, 2, 0, STABLE));
        assertThat(first.point().bpm()).isEqualByComparingTo("78.5928");
        assertThat(second.point().bpm()).isEqualByComparingTo(first.point().bpm());
        assertThat(first.point().elapsedSeconds()).isEqualTo(2);
        assertThat(first.point().executionId()).isEqualTo(1);
        assertThat(second.point().executionId()).isEqualTo(2);
        assertThat(first.finished()).isFalse();

        var finish = wire.apply(next(1, 1, 1, null));
        assertThat(finish.point()).isNull();
        assertThat(finish.finished()).isTrue();
        assertThat(wire.apply(next(2, 2, 1, null)).finished()).isTrue();
    }

    @Test
    void rejectsForeignSessionOrOutOfOrderCursorAndCancelsItsOwnRun() {
        wire.apply(next(1, 1, 0, STABLE));
        assertThatThrownBy(() -> wire.apply(next(2, 1, 1, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> wire.apply(next(1, 1, 0, null))).isInstanceOf(IllegalArgumentException.class);
        wire.apply(new IotProtocol.Request(IotProtocol.Command.DISCARD, 0, 1, 1, 0, null));
        assertThatThrownBy(() -> wire.apply(next(1, 1, 1, null))).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ws://127.0.0.1:8080/ws/iot", "ws://localhost:8080/ws/iot", "wss://backend.example/ws/iot"})
    void acceptsTlsAndLocalDevelopmentEndpoints(String endpoint) {
        assertThat(IotSimulationClient.validateEndpoint(endpoint).toString()).isEqualTo(endpoint);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ws://backend.example/ws/iot", "http://localhost/ws/iot", "wss://backend.example/other",
            "wss://user@backend.example/ws/iot", "wss://backend.example/ws/iot?token=abc"})
    void rejectsCleartextRemoteOrMisconfiguredEndpoints(String endpoint) {
        assertThatThrownBy(() -> IotSimulationClient.validateEndpoint(endpoint)).isInstanceOf(IllegalArgumentException.class);
    }

    private static IotProtocol.Request next(long session, long execution, int index, SimulationParameters parameters) {
        return new IotProtocol.Request(IotProtocol.Command.NEXT, index + 1L, session, execution, index, parameters);
    }
}
