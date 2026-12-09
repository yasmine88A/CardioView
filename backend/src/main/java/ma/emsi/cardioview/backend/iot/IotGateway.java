package ma.emsi.cardioview.backend.iot;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import ma.emsi.cardioview.simulation.IotProtocol;
import ma.emsi.cardioview.simulation.SimulationParameters;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class IotGateway extends TextWebSocketHandler {
    private final ObjectMapper json;
    private final ObjectReader replies;
    private final AtomicReference<Peer> active = new AtomicReference<>();

    IotGateway(ObjectMapper json) {
        this.json = json;
        replies = json.readerFor(IotProtocol.Response.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

    public Link requireLink() {
        var peer = active.get();
        if (peer == null || !peer.isAvailable()) {
            throw new Unavailable();
        }
        return peer;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws IOException {
        socket.setTextMessageSizeLimit(IotProtocol.MAX_MESSAGE_SIZE);
        socket.setBinaryMessageSizeLimit(IotProtocol.MAX_MESSAGE_SIZE);
        var peer = new Peer(socket);
        if (!active.compareAndSet(null, peer)) {
            socket.close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) throws IOException {
        var peer = active.get();
        if (peer != null && peer.socket == socket) {
            IotProtocol.Response response;
            try {
                response = replies.readValue(message.getPayload());
                if (response == null || response.requestId() <= 0) {
                    throw new IllegalArgumentException("Réponse IoT invalide.");
                }
            } catch (IOException | IllegalArgumentException failure) {
                disconnect(peer);
                socket.close(CloseStatus.BAD_DATA);
                return;
            }
            // Réponse liée à une demande en cours. Les doublons et réponses périmées sont ignorés.
            var pending = peer.pending.remove(response.requestId());
            if (pending != null) {
                pending.complete(response);
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable error) throws IOException {
        afterConnectionClosed(socket, CloseStatus.SERVER_ERROR);
        if (socket.isOpen()) {
            socket.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        var peer = active.get();
        if (peer != null && peer.socket == socket) {
            disconnect(peer);
        }
    }

    private void disconnect(Peer peer) {
        active.compareAndSet(peer, null);
        peer.pending.forEach((id, future) -> future.completeExceptionally(new Unavailable()));
        peer.pending.clear();
    }

    public interface Link {
        boolean isAvailable();

        IotProtocol.Response next(long seanceId, long executionId, int index, SimulationParameters parameters);

        void discard(long seanceId, long executionId);
    }

    public static final class Unavailable extends RuntimeException {
        public Unavailable() {
            super("Le simulateur IoT est indisponible.");
        }
    }

    private final class Peer implements Link {
        private final WebSocketSession socket;
        private final AtomicLong requests = new AtomicLong();
        private final ConcurrentHashMap<Long, CompletableFuture<IotProtocol.Response>> pending = new ConcurrentHashMap<>();

        private Peer(WebSocketSession socket) {
            this.socket = socket;
        }

        @Override
        public boolean isAvailable() {
            return active.get() == this && socket.isOpen();
        }

        @Override
        public IotProtocol.Response next(long seanceId, long executionId, int index, SimulationParameters parameters) {
            long id = requests.incrementAndGet();
            var future = new CompletableFuture<IotProtocol.Response>();
            pending.put(id, future);
            try {
                send(new IotProtocol.Request(IotProtocol.Command.NEXT, id, seanceId, executionId, index, parameters));
                return future.get(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new Unavailable();
            } catch (ExecutionException | TimeoutException failure) {
                throw new Unavailable();
            } finally {
                pending.remove(id, future);
            }
        }

        @Override
        public void discard(long seanceId, long executionId) {
            try {
                send(new IotProtocol.Request(IotProtocol.Command.DISCARD, 0, seanceId, executionId, 0, null));
            } catch (Unavailable disconnected) {
                // Le moteur libère sa mémoire à la fermeture de la connexion.
            }
        }

        private synchronized void send(IotProtocol.Request request) {
            if (!isAvailable()) {
                throw new Unavailable();
            }
            try {
                socket.sendMessage(new TextMessage(json.writeValueAsString(request)));
            } catch (IOException | IllegalStateException failure) {
                disconnect(this);
                try {
                    socket.close(CloseStatus.SERVER_ERROR);
                } catch (IOException ignored) {
                    // Connexion déjà hors service.
                }
                throw new Unavailable();
            }
        }
    }
}
