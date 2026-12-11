package ma.emsi.cardioview.backend.surveillance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.auth.AccountProvisioner;
import ma.emsi.cardioview.backend.support.IsolatedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;

import static ma.emsi.cardioview.backend.domain.Role.OPERATEUR_SUIVI;
import static ma.emsi.cardioview.backend.domain.Role.RESPONSABLE_DONNEES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "cardioview.surveillance.min-bpm=75")
@AutoConfigureMockMvc
@ActiveProfiles("bf12")
@EnabledIfSystemProperty(named = "cardioview.bf12.integration", matches = "true")
class SurveillanceIntegrationTest {
    private static final String DB = "cardioview_test_bf12";
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 11, 9, 0);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        IsolatedPostgres.configure(properties, DB, 55446);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired AccountProvisioner accounts;

    @BeforeEach
    void confirmTarget() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo(DB);
    }

    @Test
    void importedAlertUsesOnlyThePositionsReplayedByEachExecution() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var csv = new MockMultipartFile("file", "scenario-bf12.csv", "text/csv",
                "Time [s],HR\n0,80\n1,81\n2,56\n3,90\n4,91\n".getBytes(StandardCharsets.UTF_8));
        long seance = body(mvc.perform(multipart("/seances/import").file(csv).session(owner).with(csrf()))
                .andExpect(status().isCreated())).get("seanceId").longValue();
        long id = prepareImported(owner, seance);
        long second = prepareImported(owner, seance);
        activate(id, 2);
        activate(second, 1);

        var before = jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id=? ORDER BY id", seance);
        read(owner, id).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.source").value("IMPORTED")).andExpect(jsonPath("$.position").value(2))
                .andExpect(jsonPath("$.status").value("NORMAL")).andExpect(jsonPath("$.bpm").value(81))
                .andExpect(jsonPath("$.rules.minBpm").value(75));
        read(owner, second).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NON_EVALUABLE"))
                .andExpect(jsonPath("$.bpm").value(80)).andExpect(jsonPath("$.reasons[0]").value("HISTORIQUE_INSUFFISANT"));
        activate(id, 3);
        read(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ALERTE_POTENTIELLE"))
                .andExpect(jsonPath("$.executionId").value(id)).andExpect(jsonPath("$.seanceId").value(seance))
                .andExpect(jsonPath("$.bpm").value(56)).andExpect(jsonPath("$.elapsedSeconds").value(2))
                .andExpect(jsonPath("$.reasons[0]").value("BPM_SOUS_LIMITE"))
                .andExpect(jsonPath("$.reasons[1]").value("VARIATION_BRUSQUE"));
        activate(id, 5);
        read(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NORMAL"));
        assertThat(jdbc.queryForList("SELECT * FROM cardioview.mesure WHERE seance_id=? ORDER BY id", seance)).isEqualTo(before);
    }

    @Test
    void simulatedWindowExcludesFutureAndOtherExecutionsInTheSameSession() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var simulation = prepareSimulation(owner);
        long id = simulation.get("id").longValue();
        long seance = simulation.get("seanceId").longValue();
        long other = prepareSimulation(owner).get("id").longValue();
        jdbc.update("UPDATE cardioview.execution SET seance_id=? WHERE id=?", seance, other);
        activate(id, 2);
        activate(other, 2);
        measure(seance, id, 0, 82);
        measure(seance, id, 1, 84);
        measure(seance, id, 3, 155); // La mesure future ne remplace jamais la position 3 manquante.
        measure(seance, other, 0, 140);
        measure(seance, other, 1, 145);
        read(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.source").value("SIMULATED"))
                .andExpect(jsonPath("$.status").value("NORMAL")).andExpect(jsonPath("$.bpm").value(84));
        read(owner, other).andExpect(status().isOk()).andExpect(jsonPath("$.reasons[0]").value("BPM_AU_DESSUS_LIMITE"));
        activate(id, 3);
        read(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NON_EVALUABLE"))
                .andExpect(jsonPath("$.reasons[0]").value("MESURE_MANQUANTE")).andExpect(jsonPath("$.bpm").doesNotExist());
    }

    @Test
    void requiresAnAuthenticatedOperatorWhoOwnsBothResources() throws Exception {
        var owner = login(OPERATEUR_SUIVI);
        var simulation = prepareSimulation(owner);
        long id = simulation.get("id").longValue();
        mvc.perform(get("/executions/{id}/surveillance", id)).andExpect(status().isUnauthorized());
        read(login(RESPONSABLE_DONNEES), id).andExpect(status().isForbidden());
        read(login(OPERATEUR_SUIVI), id).andExpect(status().isForbidden());
        read(owner, id).andExpect(status().isOk()).andExpect(jsonPath("$.reasons[0]").value("AUCUNE_MESURE"));
        jdbc.update("UPDATE cardioview.seance SET createur_id=(SELECT max(id) FROM cardioview.utilisateur) WHERE id=?",
                simulation.get("seanceId").longValue());
        read(owner, id).andExpect(status().isForbidden());
    }

    private void measure(long seance, long execution, int index, int bpm) {
        jdbc.update("""
                INSERT INTO cardioview.mesure(seance_id, execution_id, index_mesure, elapsed_seconds, bpm, qualite, source)
                VALUES (?, ?, ?, ?, ?, 'VALIDATED', 'SIMULATED')
                """, seance, execution, index, index + 1, bpm);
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
                        {"dureeSecondes":20,"intervalleSecondes":1,"scenario":"STABLE","bpmInitial":80,"graine":42}
                        """)).andExpect(status().isCreated()));
    }

    private ResultActions read(MockHttpSession session, long id) throws Exception {
        return mvc.perform(get("/executions/{id}/surveillance", id).session(session));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpSession login(String role) throws Exception {
        String name = "bf12-" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        accounts.create(name, "Compte BF12", password, Set.of(role));
        return (MockHttpSession) mvc.perform(post("/auth/login").param("login", name)
                .param("password", password).with(csrf())).andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
}
