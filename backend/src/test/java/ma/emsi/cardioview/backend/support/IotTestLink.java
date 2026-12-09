package ma.emsi.cardioview.backend.support;

import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.simulation.BpmSequence;
import ma.emsi.cardioview.simulation.IotProtocol;
import ma.emsi.cardioview.simulation.SimulationParameters;

import java.util.concurrent.ConcurrentHashMap;

/** Double de test utilisant le moteur réel, pour l'horloge virtuelle et le protocole du backend. */
public final class IotTestLink implements IotGateway.Link {
    private final ConcurrentHashMap<Long, BpmSequence> sequences = new ConcurrentHashMap<>();

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public IotProtocol.Response next(long seanceId, long executionId, int index, SimulationParameters parameters) {
        return reply(new IotProtocol.Request(IotProtocol.Command.NEXT, 1L, seanceId, executionId, index, parameters));
    }

    public IotProtocol.Response reply(IotProtocol.Request request) {
        if (request.command() == IotProtocol.Command.DISCARD) {
            discard(request.seanceId(), request.executionId());
            return null;
        }
        if (request.parameters() != null) {
            sequences.put(request.executionId(), new BpmSequence(request.seanceId(), request.executionId(), request.parameters()));
        }
        var step = sequences.get(request.executionId()).advance();
        if (step.finished()) {
            discard(request.seanceId(), request.executionId());
        }
        return new IotProtocol.Response(request.requestId(), request.seanceId(), request.executionId(), request.index(),
                step.point(), step.finished());
    }

    @Override
    public void discard(long seanceId, long executionId) {
        sequences.remove(executionId);
    }
}
