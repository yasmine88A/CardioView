package ma.emsi.cardioview.backend.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.cardioview.backend.domain.TypeModele;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.Status.*;
import static org.assertj.core.api.Assertions.*;

class FastApiClientTest {
    private static final FastApiClient.Input INPUT = new FastApiClient.Input(101, 10, List.of());
    private static final String RESPONSE = """
            {"model":"XGBoost","version":"bidmc-xgboost-v1","forecast_at":101,"horizon_seconds":10,
             "status":"OK","bpm":null,"trend":"HAUSSE","reason":null,"experimental":true}
            """;

    @Test
    void verifiesContractOverHttpAndRejectsInvalidOutputs() throws Exception {
        var mapper = new ObjectMapper();
        var response = new AtomicReference<>(RESPONSE);
        var sent = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/predict/xgboost", exchange -> {
            try (exchange) {
                sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client = new FastApiClient(mapper, local(server));
            var result = client.predict(TypeModele.XGBOOST, INPUT);
            assertThat(result.status()).isEqualTo(OK);
            assertThat(result.trend()).isEqualTo("HAUSSE");
            assertThat(mapper.readTree(sent.get())).isEqualTo(mapper.readTree(
                    "{\"forecast_at\":101,\"horizon_seconds\":10,\"measurements\":[]}"));
            for (String invalid : List.of(
                    RESPONSE.replace("101", "102"),
                    RESPONSE.replace("v1", "v2"),
                    RESPONSE.replace("10,", "30,"),
                    RESPONSE.replace("HAUSSE", "AUTRE"),
                    RESPONSE.replace("true", "false"),
                    RESPONSE + "{}",
                    "[]",
                    "{",
                    " ".repeat(8193))) {
                response.set(invalid);
                assertThat(client.predict(TypeModele.XGBOOST, INPUT).status()).isEqualTo(INVALID_RESPONSE);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void appliesReadTimeoutAndReportsConnectionFailure() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/predict/arima", exchange -> {
            try (exchange) {
                Thread.sleep(350);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        var client = new FastApiClient(new ObjectMapper(), local(server), 150, 100);
        server.start();
        try {
            var result = client.predict(TypeModele.ARIMA, INPUT);
            assertThat(result.status()).isEqualTo(SERVICE_UNAVAILABLE);
            assertThat(result.reason()).isEqualTo("FASTAPI_TIMEOUT");
        } finally {
            server.stop(0);
        }
        assertThat(client.predict(TypeModele.ARIMA, INPUT).reason()).isEqualTo("FASTAPI_UNREACHABLE");
    }

    @Test
    void permitsOnlyConfiguredLocalOrigin() {
        for (String url : List.of("http://example.invalid:8000", "http://0.0.0.0:8000", "http://127.0.0.1:8000/extra",
                "http://localhost:8000?url=x", "http://name@127.0.0.1:8000", "http://127.0.0.1")) {
            assertThatIllegalArgumentException().isThrownBy(() -> new FastApiClient(new ObjectMapper(), url));
        }
    }

    private static String local(HttpServer server) {
        return "http://localhost:" + server.getAddress().getPort();
    }
}
