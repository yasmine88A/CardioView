package ma.emsi.cardioview.backend.suivi;

import ma.emsi.cardioview.backend.auth.CardioUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Configuration
@EnableWebSocket
@EnableScheduling
class SuiviWebSocketConfig implements WebSocketConfigurer {
    private final SuiviChannel channel;
    private final SuiviAccess access;
    private final List<String> allowedOrigins;

    SuiviWebSocketConfig(SuiviChannel channel, SuiviAccess access,
                         @Value("${cardioview.suivi.allowed-origins:}") String origins) {
        this.channel = channel;
        this.access = access;
        allowedOrigins = Arrays.stream(origins.split(",")).map(String::trim).filter(origin -> !origin.isEmpty())
                .map(SuiviWebSocketConfig::validateOrigin).distinct().toList();
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(channel, "/ws/suivi").addInterceptors(new SuiviHandshake())
                .setAllowedOrigins(allowedOrigins.toArray(String[]::new));
    }

    private static String validateOrigin(String origin) {
        URI uri = URI.create(origin);
        boolean http = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
        if (!http || uri.getHost() == null
                || uri.getRawUserInfo() != null || !uri.getRawPath().isEmpty()
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Une origine WebSocket doit être une origine HTTP(S) exacte.");
        }
        return origin;
    }

    private final class SuiviHandshake implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Map<String, Object> attributes) {
            var origins = request.getHeaders().get(HttpHeaders.ORIGIN);
            if (origins == null || origins.size() != 1 || !allowedOrigins.contains(origins.getFirst())) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            if (!(request instanceof ServletServerHttpRequest servlet)
                    || !(request.getPrincipal() instanceof Authentication authentication)
                    || !(authentication.getPrincipal() instanceof CardioUser user)) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            var http = servlet.getServletRequest();
            var session = http.getSession(false);
            if (session == null || !http.isRequestedSessionIdFromCookie() || !http.isRequestedSessionIdValid()) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }
            var ids = http.getParameterValues("executionId");
            if (ids == null || ids.length != 1 || !ids[0].matches("[1-9][0-9]{0,18}")) {
                response.setStatusCode(HttpStatus.BAD_REQUEST);
                return false;
            }
            long executionId;
            try {
                executionId = Long.parseLong(ids[0]);
            } catch (NumberFormatException outsideRange) {
                response.setStatusCode(HttpStatus.BAD_REQUEST);
                return false;
            }
            var subscription = new SuiviAccess.Subscription(executionId, user.getId(), user.getUsername(),
                    session, session.getId());
            if (!access.isAllowed(subscription)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            attributes.put(SuiviAccess.Subscription.class.getName(), subscription);
            return true;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Exception failure) { }
    }
}
