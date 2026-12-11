package ma.emsi.cardioview.backend.analysis;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import ma.emsi.cardioview.backend.domain.TypeModele;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.ModelResult;
import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.Status;

@Component
class FastApiClient {
    static final int HORIZON = 10;
    private static final int MAX_RESPONSE_BYTES = 8192;
    private static final Set<String> TRENDS = Set.of("BAISSE", "STABLE", "HAUSSE");
    private static final Set<String> INSUFFICIENT = Set.of(
            "HISTORY_BOUNDARY_MISSING", "HISTORY_GAP_TOO_LONG", "CONSTANT_HISTORY");
    private static final Set<String> MISSING_MODEL = Set.of(
            "MODEL_FILES_MISSING", "MODEL_FILES_UNREADABLE", "MODEL_METADATA_MISMATCH",
            "MODEL_CHECKSUM_MISMATCH", "MODEL_REFERENCE_INVALID", "MODEL_SCHEMA_MISMATCH", "MODEL_LOAD_FAILED");
    private static final Set<String> CALCULATION_FAILURES = Set.of(
            "INSUFFICIENT_HISTORY", "INVALID_HISTORY", "NON_CONVERGED", "FIT_ERROR",
            "INVALID_PREDICTION", "ARIMA_PREDICTION_FAILED", "INVALID_PROBABILITIES", "XGBOOST_PREDICTION_FAILED");

    private final RestClient http;
    private final ObjectReader json;

    @Autowired
    FastApiClient(ObjectMapper mapper, @Value("${cardioview.analysis-base-url}") String url) {
        this(mapper, url, 750, 3000);
    }

    FastApiClient(ObjectMapper mapper, String url, int connectMillis, int readMillis) {
        URI configured = URI.create(url);
        if (!"http".equals(configured.getScheme()) || configured.getHost() == null
                || !Set.of("127.0.0.1", "localhost").contains(configured.getHost())
                || configured.getRawUserInfo() != null || configured.getRawQuery() != null
                || configured.getRawFragment() != null || configured.getPort() < 1 || configured.getPort() > 65535
                || !Set.of("", "/").contains(configured.getRawPath())) {
            throw new IllegalArgumentException("L'URL FastAPI doit désigner un port HTTP local.");
        }
        var factory = new SimpleClientHttpRequestFactory();
        factory.setProxy(Proxy.NO_PROXY);
        factory.setConnectTimeout(connectMillis);
        factory.setReadTimeout(readMillis);
        // Use a literal loopback address, a fixed route and a factory that does not follow POST redirects.
        http = RestClient.builder().baseUrl("http://127.0.0.1:" + configured.getPort())
                .requestFactory(factory).build();
        json = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    record Point(long elapsed_seconds, BigDecimal bpm) { }
    record Input(long forecast_at, int horizon_seconds, List<Point> measurements) { }

    static String version(TypeModele model) {
        return model == TypeModele.ARIMA ? "bidmc-arima-v1" : "bidmc-xgboost-v1";
    }

    ModelResult predict(TypeModele model, Input input) {
        try {
            return http.post().uri("/predict/" + model.name().toLowerCase(Locale.ROOT))
                    .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).body(input)
                    .exchange((request, response) -> {
                        int httpStatus = response.getStatusCode().value();
                        var content = response.getHeaders().getContentType();
                        if (content == null || !MediaType.APPLICATION_JSON.isCompatibleWith(content)) {
                            return invalid(model);
                        }
                        byte[] bytes = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                        if (bytes.length > MAX_RESPONSE_BYTES) {
                            return invalid(model);
                        }
                        try {
                            return decode(model, input, httpStatus, json.readTree(bytes));
                        } catch (com.fasterxml.jackson.core.JacksonException invalidJson) {
                            return invalid(model);
                        }
                    });
        } catch (RestClientException error) {
            if (error.getMostSpecificCause() instanceof SocketTimeoutException) {
                return ModelResult.unavailable(model, Status.SERVICE_UNAVAILABLE, "FASTAPI_TIMEOUT");
            }
            if (error instanceof ResourceAccessException || error.getMostSpecificCause() instanceof IOException) {
                return ModelResult.unavailable(model, Status.SERVICE_UNAVAILABLE, "FASTAPI_UNREACHABLE");
            }
            return invalid(model);
        }
    }

    private static ModelResult decode(TypeModele model, Input input, int httpStatus, JsonNode body) {
        if (body == null || !body.isObject()) return invalid(model);
        String expectedName = model == TypeModele.ARIMA ? "ARIMA" : "XGBoost";
        if (!expectedName.equals(body.path("model").textValue())
                || !version(model).equals(body.path("version").textValue())
                || !integer(body.path("forecast_at"), input.forecast_at())
                || !integer(body.path("horizon_seconds"), HORIZON)
                || !body.path("experimental").isBoolean() || !body.path("experimental").booleanValue()
                || !body.has("bpm") || !body.has("trend") || !body.has("reason")) {
            return invalid(model);
        }

        String status = body.path("status").asText();
        JsonNode bpm = body.path("bpm");
        JsonNode trend = body.path("trend");
        String reason = body.path("reason").asText("");
        if (httpStatus == 200 && "OK".equals(status) && body.path("reason").isNull()) {
            if (model == TypeModele.ARIMA && trend.isNull() && bpm.isNumber()
                    && Double.isFinite(bpm.doubleValue()) && bpm.doubleValue() > 0) {
                return new ModelResult(model, version(model), Status.OK, null, bpm.decimalValue(), null);
            }
            if (model == TypeModele.XGBOOST && bpm.isNull() && trend.isTextual() && TRENDS.contains(trend.textValue())) {
                return new ModelResult(model, version(model), Status.OK, null, null, trend.textValue());
            }
        }
        if (!bpm.isNull() || !trend.isNull()) return invalid(model);
        if (httpStatus == 200 && "INSUFFICIENT_DATA".equals(status) && INSUFFICIENT.contains(reason)) {
            return ModelResult.unavailable(model, Status.INSUFFICIENT_DATA, reason);
        }
        if (model == TypeModele.XGBOOST && httpStatus == 503 && "MODEL_UNAVAILABLE".equals(status)
                && MISSING_MODEL.contains(reason)) {
            return ModelResult.unavailable(model, Status.MODEL_UNAVAILABLE, reason);
        }
        if (httpStatus == 500 && "CALCULATION_ERROR".equals(status) && CALCULATION_FAILURES.contains(reason)) {
            return ModelResult.unavailable(model, Status.CALCULATION_ERROR, reason);
        }
        return invalid(model);
    }

    private static boolean integer(JsonNode value, long expected) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() == expected;
    }

    private static ModelResult invalid(TypeModele model) {
        return ModelResult.unavailable(model, Status.INVALID_RESPONSE, "FASTAPI_INVALID_RESPONSE");
    }
}
