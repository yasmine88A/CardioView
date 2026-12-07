package ma.emsi.cardioview.backend.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.auth.CardioUser;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static ma.emsi.cardioview.backend.domain.Role.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("c3-21")
@EnabledIfSystemProperty(named = "cardioview.c321.integration", matches = "true")
class PreparationApiIntegrationTest {
    private static final String DB = "cardioview_test_c3_21";
    private static final String SIMULATION = """
            {"dureeSecondes":120,"intervalleSecondes":2,"scenario":"STABLE","bpmInitial":75.125,"graine":42}
            """;

    @DynamicPropertySource
    static void targetIsolatedDatabase(DynamicPropertyRegistry registry) {
        IsolatedPostgres.configure(registry, DB, 55438);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountProvisioner accounts;

    @BeforeEach
    void requireIsolatedDatabase() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo(DB);
    }

    private record Token(MockHttpSession session, String header, String value) { }
    private record Client(CardioUser.Profile profile, Token token) { }

    private Token token(MockHttpSession session) throws Exception {
        var request = get("/auth/csrf");
        if (session != null) request.session(session);
        var response = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var data = json.readTree(response.getResponse().getContentAsByteArray());
        return new Token((MockHttpSession) response.getRequest().getSession(false),
                data.path("headerName").asText(), data.path("token").asText());
    }

    private Client client(String... roles) throws Exception {
        String login = "rest-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        var profile = accounts.create(login, "Fixture API", password, Set.of(roles));
        var csrf = token(null);
        var response = send(post("/auth/login").param("login", login).param("password", password), csrf)
                .andExpect(status().isOk()).andReturn();
        return new Client(profile, token((MockHttpSession) response.getRequest().getSession(false)));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, Token csrf) throws Exception {
        return mvc.perform(request.session(csrf.session()).header(csrf.header(), csrf.value()));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private long imported(Client client, String filename) throws Exception {
        var csv = new MockMultipartFile("file", filename, "text/csv",
                "Time [s],HR\n0,72\n1.5,73\n".getBytes(StandardCharsets.UTF_8));
        return body(send(multipart("/seances/import").file(csv), client.token())
                .andExpect(status().isCreated())).path("seanceId").asLong();
    }

    private ResultActions simulate(Client client, String body) throws Exception {
        return send(post("/simulations").contentType(MediaType.APPLICATION_JSON).content(body), client.token());
    }

    private List<Long> counts() {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM cardioview.seance),
                       (SELECT count(*) FROM cardioview.configuration_simulation),
                       (SELECT count(*) FROM cardioview.execution),
                       (SELECT count(*) FROM cardioview.mesure)
                """, (row, index) -> List.of(row.getLong(1), row.getLong(2), row.getLong(3), row.getLong(4)));
    }

    @Test
    void listsOnlyOwnedSessionSummariesWithStablePagingAndSourceFilter() throws Exception {
        var owner = client(OPERATEUR_SUIVI);
        long importedId = imported(owner, "own.csv");
        imported(client(OPERATEUR_SUIVI), "foreign.csv");
        long simulatedId = body(simulate(owner, SIMULATION).andExpect(status().isCreated())).path("seanceId").asLong();

        mvc.perform(get("/seances").session(owner.token().session()).param("size", "1"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.hasNext").value(true)).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(simulatedId))
                .andExpect(jsonPath("$.content[0].source").value("SIMULATED"))
                .andExpect(jsonPath("$.content[0].nbMesures").value(0))
                .andExpect(jsonPath("$.content[0].dureeSecondes").value(120))
                .andExpect(jsonPath("$.content[0].dateCreation").isString());

        var result = mvc.perform(get("/seances").session(owner.token().session()).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.content[0].id").value(importedId))
                .andExpect(jsonPath("$.content[0].nomFichier").value("own.csv"))
                .andExpect(jsonPath("$.content[0].nbMesures").value(2))
                .andExpect(jsonPath("$.content[0].dureeSecondes").value(1.5));
        var fields = new ArrayList<String>();
        body(result).path("content").get(0).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "source", "dateCreation", "nomFichier", "nbMesures", "dureeSecondes");

        mvc.perform(get("/seances").session(owner.token().session()).param("source", "IMPORTED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(importedId));
        mvc.perform(get("/seances").session(owner.token().session()).param("source", "SIMULATED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(simulatedId));
        mvc.perform(get("/seances").session(owner.token().session()).param("page", "10"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void createsPreparedSimulationAndPersistsConfigurationWithoutMeasures() throws Exception {
        var operator = client(OPERATEUR_SUIVI, RESPONSABLE_DONNEES);
        var data = body(simulate(operator, SIMULATION).andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.operateurId").value(operator.profile().id()))
                .andExpect(jsonPath("$.source").value("SIMULATED"))
                .andExpect(jsonPath("$.etat.etat").value("PREPARED"))
                .andExpect(jsonPath("$.etat.positionCourante").value(0))
                .andExpect(jsonPath("$.configuration.bpmInitial").value(75.125))
                .andExpect(jsonPath("$.configuration.graine").value(42)));
        assertThat(data.path("etat").path("dateDebut").isNull()).isTrue();
        assertThat(data.path("etat").path("dateFin").isNull()).isTrue();
        assertThat(data.path("bilanImport").isNull()).isTrue();
        var row = jdbc.queryForMap("""
                SELECT s.createur_id, e.operateur_id, e.etat, c.duree_secondes, c.intervalle_secondes,
                       c.scenario, c.bpm_initial::text, c.graine,
                       (SELECT count(*) FROM cardioview.mesure m WHERE m.seance_id=s.id) AS points
                FROM cardioview.execution e JOIN cardioview.seance s ON s.id=e.seance_id
                JOIN cardioview.configuration_simulation c ON c.id=e.configuration_simulation_id
                WHERE e.id=? AND s.id=?
                """, data.path("id").asLong(), data.path("seanceId").asLong());
        assertThat(row).containsEntry("createur_id", operator.profile().id())
                .containsEntry("operateur_id", operator.profile().id()).containsEntry("etat", "PREPARED")
                .containsEntry("duree_secondes", 120).containsEntry("intervalle_secondes", 2)
                .containsEntry("scenario", "STABLE").containsEntry("bpm_initial", "75.125")
                .containsEntry("graine", 42L).containsEntry("points", 0L);
        var withoutSeed = body(simulate(operator, SIMULATION.replace(",\"graine\":42", ""))
                .andExpect(status().isCreated()));
        assertThat(withoutSeed.path("configuration").path("graine").isNull()).isTrue();
    }

    @Test
    void twoExecutionsShareTheSameCsvAndMeasurements() throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        long session = imported(operator, "original.csv");
        var original = jdbc.queryForObject("select md5(to_jsonb(s)::text) from cardioview.seance s where id=?", String.class, session);
        var measures = jdbc.queryForList("select to_jsonb(m)::text from cardioview.mesure m where seance_id=? order by index_mesure",
                String.class, session);
        var first = body(send(post("/seances/{id}/executions", session), operator.token())
                .andExpect(status().isCreated()).andExpect(jsonPath("$.seanceId").value(session))
                .andExpect(jsonPath("$.operateurId").value(operator.profile().id()))
                .andExpect(jsonPath("$.etat.etat").value("PREPARED"))
                .andExpect(jsonPath("$.source").value("IMPORTED"))
                .andExpect(jsonPath("$.bilanImport.rowsAccepted").value(2)));
        var second = body(send(post("/seances/{id}/executions", session), operator.token())
                .andExpect(status().isCreated()).andExpect(jsonPath("$.seanceId").value(session)));
        assertThat(second.path("id")).isNotEqualTo(first.path("id"));
        assertThat(second.path("configuration").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from cardioview.execution where seance_id=? and etat='PREPARED'",
                Long.class, session)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select md5(to_jsonb(s)::text) from cardioview.seance s where id=?", String.class, session))
                .isEqualTo(original);
        assertThat(jdbc.queryForList("select to_jsonb(m)::text from cardioview.mesure m where seance_id=? order by index_mesure",
                String.class, session)).isEqualTo(measures);
    }

    @Test
    void requiresAuthenticationAndKeepsTheRoleBoundary() throws Exception {
        var responsible = client(RESPONSABLE_DONNEES);
        long owned = imported(responsible, "responsible.csv");
        var before = counts();
        mvc.perform(get("/seances")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        send(post("/simulations").contentType(MediaType.APPLICATION_JSON).content(SIMULATION), token(null))
                .andExpect(status().isUnauthorized());
        send(post("/seances/{id}/executions", owned), token(null)).andExpect(status().isUnauthorized());
        mvc.perform(get("/seances").session(responsible.token().session())).andExpect(status().isForbidden());
        simulate(responsible, SIMULATION).andExpect(status().isForbidden());
        send(post("/seances/{id}/executions", owned), responsible.token()).andExpect(status().isForbidden());
        mvc.perform(get("/seances/{id}/bilan-import", owned).session(responsible.token().session()))
                .andExpect(status().isOk());
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void csrfIsRequiredForBothWritesAndClosedRoutesStayClosed() throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        long session = imported(operator, "csrf.csv");
        var before = counts();
        mvc.perform(post("/simulations").session(operator.token().session()).contentType(MediaType.APPLICATION_JSON)
                .content(SIMULATION)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(post("/seances/{id}/executions", session).session(operator.token().session())
                .header(operator.token().header(), "invalid")).andExpect(status().isForbidden());
        send(post("/executions/1/demarrer"), operator.token()).andExpect(status().isForbidden());
        send(post("/executions/1/analyses"), operator.token()).andExpect(status().isForbidden());
        mvc.perform(get("/seances/{id}/mesures", session).session(operator.token().session())).andExpect(status().isForbidden());
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void foreignAndUnknownSessionsHaveTheSameDenialAndOwnWrongSourceIsAConflict() throws Exception {
        long foreign = imported(client(OPERATEUR_SUIVI), "foreign.csv");
        var operator = client(OPERATEUR_SUIVI);
        long simulated = body(simulate(operator, SIMULATION).andExpect(status().isCreated())).path("seanceId").asLong();
        var before = counts();
        var foreignError = body(send(post("/seances/{id}/executions", foreign), operator.token())
                .andExpect(status().isForbidden()));
        var unknownError = body(send(post("/seances/{id}/executions", Long.MAX_VALUE), operator.token())
                .andExpect(status().isForbidden()));
        assertThat(foreignError).isEqualTo(unknownError);
        send(post("/seances/{id}/executions", simulated), operator.token())
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INCOMPATIBLE_SESSION_SOURCE"));
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void currentSessionLosesAccessWhenAccountIsDisabled() throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        jdbc.update("update cardioview.utilisateur set actif=false where id=?", operator.profile().id());
        mvc.perform(get("/seances").session(operator.token().session())).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedListParametersAndExecutionIdsReturnStructuredBadRequest() throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        for (String[] pair : List.of(new String[]{"page", "-1"}, new String[]{"size", "0"},
                new String[]{"size", "101"}, new String[]{"page", "abc"}, new String[]{"source", "UNKNOWN"})) {
            mvc.perform(get("/seances").session(operator.token().session()).param(pair[0], pair[1]))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        for (String id : List.of("0", "-1", "abc", "9223372036854775808")) {
            send(post("/seances/{id}/executions", id), operator.token())
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "{}", "null",
            "{\"dureeSecondes\":0,\"intervalleSecondes\":2,\"scenario\":\"STABLE\",\"bpmInitial\":75}",
            "{\"dureeSecondes\":1.5,\"intervalleSecondes\":2,\"scenario\":\"STABLE\",\"bpmInitial\":75}",
            "{\"dureeSecondes\":120,\"intervalleSecondes\":2,\"scenario\":0,\"bpmInitial\":75}",
            "{\"dureeSecondes\":120,\"intervalleSecondes\":2,\"scenario\":\"UNKNOWN\",\"bpmInitial\":75}",
            "{\"dureeSecondes\":120,\"intervalleSecondes\":2,\"scenario\":\"STABLE\",\"bpmInitial\":0}",
            "{\"dureeSecondes\":120,\"intervalleSecondes\":2,\"scenario\":\"STABLE\",\"bpmInitial\":75,\"graine\":1.5}",
            "{\"dureeSecondes\":120,\"intervalleSecondes\":2,\"scenario\":\"STABLE\",\"bpmInitial\":75,\"operateurId\":1}"})
    void invalidSimulationPayloadCannotWriteRows(String payload) throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        var before = counts();
        simulate(operator, payload).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void simulationRequiresJson() throws Exception {
        var operator = client(OPERATEUR_SUIVI);
        var before = counts();
        send(post("/simulations").contentType(MediaType.TEXT_PLAIN).content(SIMULATION), operator.token())
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        assertThat(counts()).isEqualTo(before);
    }
}
