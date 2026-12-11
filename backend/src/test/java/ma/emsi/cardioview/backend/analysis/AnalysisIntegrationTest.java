package ma.emsi.cardioview.backend.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.domain.TypeModele;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

import static ma.emsi.cardioview.backend.analysis.AnalysisResponse.Status.OK;
import static ma.emsi.cardioview.backend.domain.Role.OPERATEUR_SUIVI;
import static ma.emsi.cardioview.backend.domain.Role.RESPONSABLE_DONNEES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("c4-18")
@EnabledIfSystemProperty(named = "cardioview.c418.integration", matches = "true")
class AnalysisIntegrationTest {
    private static final String DATABASE = "cardioview_test_c4_18";
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 10, 9, 0);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        IsolatedPostgres.configure(properties, DATABASE, 55438);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired AccountProvisioner accounts;
    @MockitoBean FastApiClient client;

    @BeforeEach
    void setup() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo(DATABASE);
        when(client.predict(eq(TypeModele.ARIMA), any())).thenReturn(
                new AnalysisResponse.ModelResult(TypeModele.ARIMA, FastApiClient.version(TypeModele.ARIMA),
                        OK, null, new BigDecimal("73.25"), null));
        when(client.predict(eq(TypeModele.XGBOOST), any())).thenReturn(
                new AnalysisResponse.ModelResult(TypeModele.XGBOOST, FastApiClient.version(TypeModele.XGBOOST),
                        OK, null, null, "STABLE"));
    }

    @Test
    void importedWindowStopsAtThisExecutionsPositionAndStoresBothResults() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var csv = new StringBuilder("Time [s],HR\n");
        for (int i = 0; i < 85; i++) csv.append(i).append(',').append(i < 70 ? 74 : 120).append('\n');
        long session = body(mvc.perform(multipart("/seances/import")
                .file(new MockMultipartFile("file", "c418.csv", "text/csv", csv.toString().getBytes(StandardCharsets.UTF_8)))
                .session(owner).with(csrf())).andExpect(status().isCreated())).get("seanceId").longValue();
        long execution = prepareImported(owner, session);
        long other = prepareImported(owner, session);
        activate(execution, 70);
        activate(other, 80);

        var original = jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id = ? ORDER BY id", session);
        analyse(owner, execution).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.seanceId").value(session)).andExpect(jsonPath("$.source").value("IMPORTED"))
                .andExpect(jsonPath("$.position").value(70)).andExpect(jsonPath("$.forecastAt").value(69))
                .andExpect(jsonPath("$.horizonSeconds").value(10)).andExpect(jsonPath("$.arima.bpm").value(73.25))
                .andExpect(jsonPath("$.xgboost.trend").value("STABLE")).andExpect(jsonPath("$.experimental").value(true));

        var sent = ArgumentCaptor.forClass(FastApiClient.Input.class);
        verify(client).predict(eq(TypeModele.ARIMA), sent.capture());
        verify(client).predict(TypeModele.XGBOOST, sent.getValue());
        assertThat(sent.getValue().measurements()).hasSize(60).allSatisfy(
                point -> assertThat(point.bpm()).isEqualByComparingTo("74"));
        assertThat(sent.getValue().measurements().getFirst().elapsed_seconds()).isEqualTo(10);
        assertThat(sent.getValue().measurements().getLast().elapsed_seconds()).isEqualTo(69);
        assertThat(jdbc.queryForList("SELECT modele FROM cardioview.resultat_modele WHERE execution_id=? AND instant_reference=? ORDER BY modele",
                String.class, execution, START.plusSeconds(69))).containsExactly("ARIMA", "XGBOOST");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cardioview.resultat_modele WHERE execution_id=?", Integer.class, other)).isZero();
        assertThat(jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id = ? ORDER BY id", session)).isEqualTo(original);
    }

    @Test
    void simulatedWindowExcludesNotYetCommittedPositionAndOtherExecutions() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var view = prepareSimulation(owner);
        long execution = view.get("id").longValue();
        long session = view.get("seanceId").longValue();
        long other = prepareSimulation(owner).get("id").longValue();
        // Deux exécutions de la même séance, avec leurs configurations et leurs mesures propres.
        jdbc.update("UPDATE cardioview.execution SET seance_id=? WHERE id=?", session, other);
        activate(execution, 61);
        activate(other, 70);
        insertSimulated(session, execution, 62, 80);
        insertSimulated(session, other, 70, 150);
        analyse(owner, execution).andExpect(status().isOk()).andExpect(jsonPath("$.source").value("SIMULATED"))
                .andExpect(jsonPath("$.forecastAt").value(61));
        var sent = ArgumentCaptor.forClass(FastApiClient.Input.class);
        verify(client).predict(eq(TypeModele.ARIMA), sent.capture());
        assertThat(sent.getValue().measurements()).hasSize(60).allSatisfy(
                point -> assertThat(point.bpm()).isEqualByComparingTo("80"));
        assertThat(sent.getValue().measurements().getLast().elapsed_seconds()).isEqualTo(61);
    }

    @Test
    void requiresLiveSessionOperatorOwnershipAndCsrfBeforeSendingData() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        long id = prepareSimulation(owner).get("id").longValue();
        long session = jdbc.queryForObject("SELECT seance_id FROM cardioview.execution WHERE id=?", Long.class, id);
        mvc.perform(post("/executions/{id}/analyses", id).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/executions/{id}/analyses", id).session(owner)).andExpect(status().isForbidden());
        analyse(login(RESPONSABLE_DONNEES), id).andExpect(status().isForbidden());
        analyse(login(OPERATEUR_SUIVI), id).andExpect(status().isForbidden());
        jdbc.update("UPDATE cardioview.seance SET createur_id=(SELECT max(id) FROM cardioview.utilisateur) WHERE id=?", session);
        analyse(owner, id).andExpect(status().isForbidden());
        verifyNoInteractions(client);
    }

    @Test
    void preparedExecutionReturnsInsufficientDataWithoutCallingModels() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        long id = prepareSimulation(owner).get("id").longValue();
        analyse(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.forecastAt").doesNotExist())
                .andExpect(jsonPath("$.arima.status").value("INSUFFICIENT_DATA"))
                .andExpect(jsonPath("$.xgboost.reason").value("NO_CONFIRMED_MEASUREMENT"));
        verifyNoInteractions(client);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cardioview.resultat_modele WHERE execution_id=?", Integer.class, id)).isZero();
    }

    @Test
    void fractionalTimesAreNeverRoundedIntoTheModelWindow() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var simulated = prepareSimulation(owner);
        long execution = simulated.get("id").longValue();
        long session = simulated.get("seanceId").longValue();
        activate(execution, 60);
        insertSimulated(session, execution, 60, 80);
        jdbc.update("UPDATE cardioview.mesure SET elapsed_seconds=59.75 WHERE execution_id=? AND index_mesure=59",
                execution);
        analyse(owner, execution).andExpect(status().isOk())
                .andExpect(jsonPath("$.forecastAt").doesNotExist())
                .andExpect(jsonPath("$.arima.reason").value("UNSUPPORTED_TIME_GRID"));
        verifyNoInteractions(client);
    }

    private void insertSimulated(long session, long id, int count, int bpm) {
        jdbc.update("""
                INSERT INTO cardioview.mesure(seance_id, execution_id, index_mesure, elapsed_seconds, bpm, qualite, source)
                SELECT ?, ?, i, i+1, ?, 'VALIDATED', 'SIMULATED' FROM generate_series(0, ? - 1) i
                """, session, id, bpm, count);
    }

    private void activate(long id, int position) {
        jdbc.update("UPDATE cardioview.execution SET etat='PAUSED',date_debut=?,position_courante=? WHERE id=?",
                START, position, id);
    }

    private long prepareImported(MockHttpSession session, long id) throws Exception {
        return body(mvc.perform(post("/seances/{id}/executions", id).session(session).with(csrf()))
                .andExpect(status().isCreated())).get("id").longValue();
    }

    private JsonNode prepareSimulation(MockHttpSession session) throws Exception {
        return body(mvc.perform(post("/simulations").session(session).with(csrf()).contentType("application/json")
                .content("""
                        {"dureeSecondes":90,"intervalleSecondes":1,"scenario":"STABLE","bpmInitial":80,"graine":42}
                        """)).andExpect(status().isCreated()));
    }

    private ResultActions analyse(MockHttpSession session, long id) throws Exception {
        return mvc.perform(post("/executions/{id}/analyses", id).session(session).with(csrf()));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpSession login(String role) throws Exception {
        String login = "analysis-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        accounts.create(login, "Compte de test C4-18", password, Set.of(role));
        return (MockHttpSession) mvc.perform(post("/auth/login").param("login", login)
                .param("password", password).with(csrf())).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
}
