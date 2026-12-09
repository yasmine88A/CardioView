package ma.emsi.cardioview.iot.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

@Component
@EnableScheduling
class IotSimulationClient implements HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(IotSimulationClient.class);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    private final ObjectMapper json;
    private final URI endpoint;
    private final String token;
    private WebSocket socket;

    IotSimulationClient(ObjectMapper json, @Value("${cardioview.backend-ws-url}") String endpoint,
                        @Value("${cardioview.iot-token:}") String token) {
        this.json = json;
        this.token = token;
        this.endpoint = validateEndpoint(endpoint);
        if (!token.isEmpty() && !token.matches("[A-Za-z0-9_-]{43,128}")) {
            throw new IllegalArgumentException("Le jeton IoT doit être une valeur base64url d'au moins 43 caractères.");
        }
    }

    static URI validateEndpoint(String value) {
        var endpoint = URI.create(value);
        var host = endpoint.getHost();
        if (host == null || endpoint.getUserInfo() != null || endpoint.getRawQuery() != null
                || endpoint.getRawFragment() != null || !"/ws/iot".equals(endpoint.getPath())
                || !("wss".equals(endpoint.getScheme()) || ("ws".equals(endpoint.getScheme()) && LOOPBACK.contains(host)))) {
            throw new IllegalArgumentException("Le canal IoT requiert wss://, sauf sur la boucle locale.");
        }
        return endpoint;
    }

    @Override
    public synchronized Health health() {
        if (token.isEmpty()) {
            return Health.unknown().build();
        }
        return connected() ? Health.up().build() : Health.down().build();
    }

    private boolean connected() {
        return socket != null && !socket.isInputClosed() && !socket.isOutputClosed();
    }

    @Scheduled(fixedDelay = 2_000)
    synchronized void connect() {
        if (token.isEmpty() || connected()) {
            return;
        }
        if (socket != null) {
            socket.abort();
        }
        try {
            socket = http.newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT)
                    .header("Authorization", "Bearer " + token)
                    .buildAsync(endpoint, new IotSimulationSocket(json))
                    .orTimeout(CONNECT_TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
        } catch (CompletionException failure) {
            log.debug("Connexion IoT indisponible.");
        }
    }

    @PreDestroy
    synchronized void disconnect() {
        if (socket != null) {
            socket.abort();
        }
        http.close();
    }
}
