package ma.emsi.cardioview.iot.integration;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import ma.emsi.cardioview.simulation.BpmSequence;
import ma.emsi.cardioview.simulation.IotProtocol;

import java.io.IOException;
import java.net.http.WebSocket;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletionStage;

final class IotSimulationSocket implements WebSocket.Listener {
    private final ObjectMapper json;
    private final ObjectReader requests;
    private final StringBuilder input = new StringBuilder();
    private final Map<Long, Run> runs = new HashMap<>();

    IotSimulationSocket(ObjectMapper json) {
        this.json = json;
        requests = json.readerFor(IotProtocol.Request.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

    @Override
    public void onOpen(WebSocket socket) {
        socket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        if (input.length() + data.length() > IotProtocol.MAX_MESSAGE_SIZE) {
            return socket.sendClose(1009, "Message IoT trop long");
        }
        input.append(data);
        if (!last) {
            socket.request(1);
            return null;
        }
        try {
            var response = apply(requests.readValue(input.toString()));
            input.setLength(0);
            if (response != null) {
                return socket.sendText(json.writeValueAsString(response), true).whenComplete((sent, failure) -> {
                    if (failure == null) {
                        socket.request(1);
                    } else {
                        socket.abort();
                    }
                });
            }
            socket.request(1);
            return null;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return socket.sendClose(1008, "Commande IoT invalide");
        }
    }

    IotProtocol.Response apply(IotProtocol.Request request) {
        if (request == null || request.command() == null || request.seanceId() <= 0
                || request.executionId() <= 0 || request.index() < 0) {
            throw new IllegalArgumentException("Identifiants IoT invalides.");
        }
        var run = runs.get(request.executionId());
        if (run != null && run.seanceId != request.seanceId()) {
            throw new IllegalArgumentException("Séance IoT incohérente.");
        }
        if (request.command() == IotProtocol.Command.DISCARD) {
            runs.remove(request.executionId());
            return null;
        }
        if (request.requestId() <= 0) {
            throw new IllegalArgumentException("Requête IoT invalide.");
        }
        if (run == null && request.index() == 0 && request.parameters() != null) {
            run = new Run(request.seanceId(), new BpmSequence(request.seanceId(), request.executionId(), request.parameters()));
            runs.put(request.executionId(), run);
        } else if (run == null || request.parameters() != null || run.index != request.index()) {
            throw new IllegalArgumentException("Position IoT incohérente.");
        }
        var step = run.sequence.advance();
        if (step.finished()) {
            runs.remove(request.executionId());
        } else {
            run.index++;
        }
        return new IotProtocol.Response(request.requestId(), request.seanceId(), request.executionId(),
                request.index(), step.point(), step.finished());
    }

    private static final class Run {
        private final long seanceId;
        private final BpmSequence sequence;
        private int index;

        private Run(long seanceId, BpmSequence sequence) {
            this.seanceId = seanceId;
            this.sequence = sequence;
        }
    }
}
