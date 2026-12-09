package ma.emsi.cardioview.backend.suivi;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
class SuiviChannel extends AbstractWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(SuiviChannel.class);

    private final SuiviAccess access;
    private final ObjectMapper json;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    // Un seul expéditeur conserve l'ordre des points et ne bloque pas le pilotage REST.
    private final ThreadPoolExecutor outbound = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(256), task -> new Thread(task, "suivi-websocket-outbound"));

    SuiviChannel(SuiviAccess access, ObjectMapper json) {
        this.access = access;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession socket) throws IOException {
        if (!(socket.getAttributes().get(SuiviAccess.Subscription.class.getName())
                instanceof SuiviAccess.Subscription subscription)) {
            socket.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        var connection = new Connection(socket, subscription);
        synchronized (connection) {
            if (check(connection)) {
                // Inscrire avant l'accusé, pour recevoir le premier point si REST démarre immédiatement.
                connections.put(socket.getId(), connection);
                send(connection, Map.of("type", "SUBSCRIBED", "executionId", subscription.executionId()));
            }
        }
    }

    @EventListener
    public void publish(SuiviPoint point) {
        dispatch(point.executionId(), point.operatorId(), Map.of("type", "POINT", "executionId", point.executionId(),
                "source", point.source(), "position", point.position(), "etat", point.etat(), "index", point.index(),
                "elapsedSeconds", point.elapsedSeconds(), "bpm", point.bpm()));
    }

    @EventListener
    public void publish(SuiviState state) {
        dispatch(state.executionId(), state.operatorId(), Map.of("type", "STATE", "executionId", state.executionId(),
                "source", state.source(), "position", state.snapshot().positionCourante(), "etat", state.snapshot().etat()));
    }

    private void dispatch(long executionId, long operatorId, Map<String, Object> message) {
        for (Connection connection : connections.values()) {
            var subscription = connection.subscription;
            if (subscription.executionId() == executionId && subscription.operatorId() == operatorId
                    && !connection.overloaded) {
                try {
                    outbound.execute(() -> deliver(connection, message));
                } catch (RejectedExecutionException full) {
                    connection.overloaded = true;
                }
            }
        }
    }

    private void deliver(Connection connection, Object message) {
        synchronized (connection) {
            if (connection.socket.isOpen() && check(connection)) {
                send(connection, message);
            }
        }
    }

    @Scheduled(fixedDelay = 1_000)
    public void revalidateConnections() {
        for (Connection connection : connections.values()) {
            synchronized (connection) {
                if (connection.socket.isOpen()) {
                    check(connection);
                }
            }
        }
    }

    private boolean check(Connection connection) {
        if (connection.overloaded) {
            close(connection, CloseStatus.SERVICE_OVERLOAD);
            return false;
        }
        try {
            if (access.isAllowed(connection.subscription) && connection.subscription.hasLiveSession()) {
                return true;
            }
            close(connection, CloseStatus.POLICY_VIOLATION);
        } catch (RuntimeException failure) {
            // Aucun détail de la session ou de l'échec de contrôle ne doit sortir sur le canal.
            log.warn("Contrôle WebSocket indisponible : {}", failure.getClass().getSimpleName());
            close(connection, CloseStatus.SERVER_ERROR);
        }
        return false;
    }

    private void send(Connection connection, Object message) {
        try {
            connection.socket.sendMessage(new TextMessage(json.writeValueAsString(message)));
        } catch (IOException | IllegalStateException failure) {
            close(connection, CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) {
        rejectInbound(socket);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession socket, BinaryMessage message) {
        rejectInbound(socket);
    }

    private void rejectInbound(WebSocketSession socket) {
        // Le protocole autorise les trames de contrôle WebSocket, sans message applicatif entrant.
        var connection = connections.get(socket.getId());
        if (connection != null) {
            synchronized (connection) {
                close(connection, CloseStatus.POLICY_VIOLATION);
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession socket, Throwable error) {
        var connection = connections.get(socket.getId());
        if (connection != null) {
            synchronized (connection) {
                close(connection, CloseStatus.SERVER_ERROR);
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        connections.remove(socket.getId());
    }

    private void close(Connection connection, CloseStatus status) {
        connections.remove(connection.socket.getId(), connection);
        try {
            if (connection.socket.isOpen()) {
                connection.socket.close(status);
            }
        } catch (IOException | IllegalStateException failure) {
            log.debug("Fermeture WebSocket déjà engagée.");
        }
    }

    @PreDestroy
    void stopDispatcher() {
        outbound.shutdownNow();
    }

    private static final class Connection {
        private final WebSocketSession socket;
        private final SuiviAccess.Subscription subscription;
        private volatile boolean overloaded;

        private Connection(WebSocketSession socket, SuiviAccess.Subscription subscription) {
            this.socket = socket;
            this.subscription = subscription;
        }
    }
}
