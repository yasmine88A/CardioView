package ma.emsi.cardioview.simulation;

/** Contrat serveur à serveur. Une requête NEXT appelle une seule échéance du générateur. */
public final class IotProtocol {
    public static final int MAX_MESSAGE_SIZE = 4096;

    private IotProtocol() { }

    public enum Command { NEXT, DISCARD }

    public record Request(Command command, long requestId, long seanceId, long executionId,
                          int index, SimulationParameters parameters) { }

    public record Response(long requestId, long seanceId, long executionId, int index,
                           SimulatedMeasurement point, boolean finished) { }
}
