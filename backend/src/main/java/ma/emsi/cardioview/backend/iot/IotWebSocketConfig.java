package ma.emsi.cardioview.backend.iot;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@Configuration
class IotWebSocketConfig implements WebSocketConfigurer {
    private final IotGateway gateway;
    private final byte[] expected;

    IotWebSocketConfig(IotGateway gateway, @Value("${cardioview.iot-token:}") String token) {
        this.gateway = gateway;
        if (!token.isEmpty() && !token.matches("[A-Za-z0-9_-]{43,128}")) {
            throw new IllegalArgumentException("Le jeton IoT doit être une valeur base64url d'au moins 43 caractères.");
        }
        expected = token.isEmpty() ? new byte[0] : ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(gateway, "/ws/iot").addInterceptors(new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler handler, Map<String, Object> attributes) {
                var remote = request.getRemoteAddress();
                boolean loopback = remote != null && remote.getAddress() != null && remote.getAddress().isLoopbackAddress();
                boolean tls = request instanceof ServletServerHttpRequest servlet && servlet.getServletRequest().isSecure();
                if ((!tls && !loopback) || request.getHeaders().containsKey(HttpHeaders.ORIGIN)) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return false;
                }
                var authorization = request.getHeaders().get(HttpHeaders.AUTHORIZATION);
                if (expected.length == 0 || authorization == null || authorization.size() != 1
                        || !MessageDigest.isEqual(expected, authorization.getFirst().getBytes(StandardCharsets.UTF_8))) {
                    response.setStatusCode(HttpStatus.UNAUTHORIZED);
                    return false;
                }
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Exception failure) { }
        });
    }
}
