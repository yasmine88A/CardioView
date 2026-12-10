package ma.emsi.cardioview.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.domain.Role;
import ma.emsi.cardioview.backend.persistence.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import static ma.emsi.cardioview.backend.domain.Role.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Sessions/filtres réels et vrais comptes PostgreSQL ; aucune transaction englobant les tests. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration")
@EnabledIfSystemProperty(named = "cardioview.integration", matches = "true")
class AuthenticationIntegrationTest {
    // Secret de test uniquement : base éphémère supprimée après les vérifications.
    private static final String PASSWORD = "Secret-construit-pour-tests!2026";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountProvisioner provisioner;
    @Autowired PasswordEncoder encoder;
    @Autowired UtilisateurRepository users;
    @Autowired SeanceRepository sessions;
    @Autowired MesureRepository measurements;
    @Autowired SeanceAccess access;

    @BeforeEach void isolateDatabase() {
        assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo("cardioview_test_c3_07");
        jdbc.execute("TRUNCATE cardioview.mesure, cardioview.seance, cardioview.utilisateur CASCADE");
    }
    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }
    private CardioUser.Profile account(String login, String... roles) {
        return provisioner.create(login, "Compte de test " + login, PASSWORD, Set.of(roles));
    }
    private record Csrf(MockHttpSession session, String header, String token) { }
    private Csrf token(MockHttpSession session) throws Exception {
        var request = get("/auth/csrf");
        if (session != null) request.session(session);
        var result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var body = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return new Csrf((MockHttpSession) result.getRequest().getSession(false), body.get("headerName").asText(), body.get("token").asText());
    }
    private MvcResult attempt(String login, String password, Csrf csrf, int expected) throws Exception {
        return mvc.perform(post("/auth/login").session(csrf.session()).header(csrf.header(), csrf.token())
                .param("login", login).param("password", password))
                .andExpect(status().is(expected)).andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn();
    }
    private MockHttpSession login(String login) throws Exception {
        return (MockHttpSession) attempt(login, PASSWORD, token(null), 200).getRequest().getSession(false);
    }
    private MockMultipartFile csv(String text) {
        return new MockMultipartFile("file", "test.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8));
    }
    private JsonNode importCsv(MockHttpSession session, String text, int expected) throws Exception {
        var csrf = token(session);
        var result = mvc.perform(multipart("/seances/import").file(csv(text)).session(session)
                .header(csrf.header(), csrf.token()).param("createurId", "999999"))
                .andExpect(status().is(expected)).andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void validLoginAndProfileForEachRole(String role) throws Exception {
        var expected = account("acteur", role);
        var before = token(null);
        String previousId = before.session().getId();
        var result = attempt("acteur", PASSWORD, before, 200);
        var body = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("id").asLong()).isEqualTo(expected.id());
        assertThat(body.get("roles").get(0).asText()).isEqualTo(role);
        assertThat(body.has("password")).isFalse();
        assertThat(body.has("passwordHash")).isFalse();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session.getId()).isNotEqualTo(previousId);
        var context = (SecurityContext) session.getAttribute("SPRING_SECURITY_CONTEXT");
        assertThat(((CardioUser) context.getAuthentication().getPrincipal()).getPassword()).isNull();
        mvc.perform(get("/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.login").value("acteur")).andExpect(jsonPath("$.roles[0]").value(role));
    }

    @Test void passwordIsSaltedHashedAndNeverStoredInClearText() {
        account("premier", RESPONSABLE_DONNEES); account("second", OPERATEUR_SUIVI);
        var hashes = jdbc.queryForList("select password_hash from cardioview.utilisateur order by login", String.class);
        assertThat(hashes).hasSize(2).allMatch(hash -> hash.startsWith("$2a$12$") && encoder.matches(PASSWORD, hash));
        assertThat(hashes.get(0)).isNotEqualTo(hashes.get(1)).isNotEqualTo(PASSWORD);
    }
    @Test void wrongUnknownInactiveAndRolelessAccountsHaveSameFailure() throws Exception {
        var user = account("acteur", RESPONSABLE_DONNEES);
        String wrong = attempt("acteur", "incorrect", token(null), 401).getResponse().getContentAsString();
        assertThat(attempt("inconnu", PASSWORD, token(null), 401).getResponse().getContentAsString()).isEqualTo(wrong);
        jdbc.update("update cardioview.utilisateur set actif=false where id=?", user.id());
        assertThat(attempt("acteur", PASSWORD, token(null), 401).getResponse().getContentAsString()).isEqualTo(wrong);
        jdbc.update("update cardioview.utilisateur set actif=true where id=?", user.id());
        jdbc.update("delete from cardioview.utilisateur_role where utilisateur_id=?", user.id());
        assertThat(attempt("acteur", PASSWORD, token(null), 401).getResponse().getContentAsString()).isEqualTo(wrong);
    }
    @Test void excessivePasswordIsRejectedWithoutServerError() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        attempt("acteur", "x".repeat(73), token(null), 401);
        attempt("acteur", "é".repeat(37), token(null), 401);
    }
    @Test void failedLoginAlsoClosesAnyPreviousAuthenticatedSession() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        var session = login("acteur");
        attempt("acteur", "incorrect", token(session), 401);
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized());
    }
    @Test void loginRequiresValidCsrfEvenWithCorrectPassword() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        mvc.perform(post("/auth/login").param("login", "acteur").param("password", PASSWORD)).andExpect(status().isForbidden());
        var csrf = token(null);
        mvc.perform(post("/auth/login").session(csrf.session()).header(csrf.header(), "invalide")
                .param("login", "acteur").param("password", PASSWORD)).andExpect(status().isForbidden());
    }
    @Test void anonymousAndBasicAuthenticationCannotAccessBusinessApis() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").with(httpBasic("acteur", PASSWORD))).andExpect(status().isUnauthorized());
        mvc.perform(multipart("/seances/import").file(csv("Time [s],HR\n0,94\n")).with(csrf()))
                .andExpect(status().isUnauthorized());
        assertThat(sessions.count()).isZero();
    }
    @Test void bothRolesCanBeAssignedWithoutPrivilegeEscalationFromLoginParameters() throws Exception {
        account("double-role", RESPONSABLE_DONNEES, OPERATEUR_SUIVI);
        mvc.perform(get("/auth/me").session(login("double-role"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(2));
        account("responsable", RESPONSABLE_DONNEES);
        var csrf = token(null);
        mvc.perform(post("/auth/login").session(csrf.session()).header(csrf.header(), csrf.token())
                .param("login", "responsable").param("password", PASSWORD).param("roles", OPERATEUR_SUIVI))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles.length()").value(1))
                .andExpect(jsonPath("$.roles[0]").value(RESPONSABLE_DONNEES));
    }
    @ParameterizedTest @ValueSource(strings = {RESPONSABLE_DONNEES, OPERATEUR_SUIVI})
    void eachRoleReallyImportsUsingAuthenticatedOwner(String role) throws Exception {
        var owner = account("acteur", role);
        var session = login("acteur");
        var receipt = importCsv(session, "Time [s],HR\n0,94\n1,95\n", 201);
        assertThat(receipt.get("createurId").asLong()).isEqualTo(owner.id()).isNotEqualTo(999999L);
        assertThat(receipt.get("rowsInserted").asInt()).isEqualTo(2);
        assertThat(measurements.count()).isEqualTo(2);
        mvc.perform(get("/seances/" + receipt.get("seanceId").asLong() + "/bilan-import").session(session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.createurId").value(owner.id()))
                .andExpect(jsonPath("$.rowsInserted").value(2));
    }
    @Test void blockedCsvCreatesNoPartialSessionAndReimportCreatesNoDuplicates() throws Exception {
        account("acteur", OPERATEUR_SUIVI);
        var session = login("acteur");
        var blocked = importCsv(session, "Time [s],HR\n2,94\n1,95\n", 422);
        assertThat(blocked.get("status").asText()).isEqualTo("REJECTED");
        assertThat(sessions.count()).isZero(); assertThat(measurements.count()).isZero();
        var first = importCsv(session, "Time [s],HR\n0,94\n1,95\n", 201);
        var again = importCsv(session, "Time [s],HR\n0,94\n1,95\n", 200);
        assertThat(again.get("seanceId")).isEqualTo(first.get("seanceId"));
        assertThat(again.get("status").asText()).isEqualTo("ALREADY_IMPORTED");
        assertThat(again.get("rowsInserted").asInt()).isZero();
        assertThat(sessions.count()).isEqualTo(1); assertThat(measurements.count()).isEqualTo(2);
    }
    @Test void anotherUsersSessionAndUnknownSessionAreBothForbidden() throws Exception {
        account("premier", RESPONSABLE_DONNEES); account("second", OPERATEUR_SUIVI);
        var first = login("premier"); var second = login("second");
        var receipt = importCsv(first, "Time [s],HR\n0,94\n", 201);
        String path = "/seances/" + receipt.get("seanceId").asLong() + "/bilan-import";
        mvc.perform(get(path).session(second)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/seances/9223372036854775807/bilan-import").session(second)).andExpect(status().isForbidden());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
    }
    @Test void unknownRoleCannotReachImporterEvenWithValidCsrf() throws Exception {
        // Autorité construite pour tester le refus de rôle ; aucun troisième rôle n'est créé en base.
        mvc.perform(multipart("/seances/import").file(csv("Time [s],HR\n0,94\n"))
                .with(user("intrus").roles("AUTRE")).with(csrf())).andExpect(status().isForbidden());
        assertThat(sessions.count()).isZero();
    }
    @Test void suiviGuardRequiresOperatorRoleAndOwner() throws Exception {
        account("responsable", RESPONSABLE_DONNEES); account("operateur", OPERATEUR_SUIVI);
        var responsible = login("responsable"); var operator = login("operateur");
        var ownData = importCsv(responsible, "Time [s],HR\n0,94\n", 201).get("seanceId").asLong();
        var ownOperator = importCsv(operator, "Time [s],HR\n0,94\n", 201).get("seanceId").asLong();
        SecurityContextHolder.setContext((SecurityContext) responsible.getAttribute("SPRING_SECURITY_CONTEXT"));
        assertThatThrownBy(() -> access.requireSuiviAccess(ownData)).isInstanceOf(AccessDeniedException.class);
        SecurityContextHolder.setContext((SecurityContext) operator.getAttribute("SPRING_SECURITY_CONTEXT"));
        assertThatCode(() -> access.requireSuiviAccess(ownOperator)).doesNotThrowAnyException();
        assertThatThrownBy(() -> access.requireSuiviAccess(ownData)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void csrfIsRenewedAfterLoginAndNeededForImportsAndLogout() throws Exception {
        account("acteur", RESPONSABLE_DONNEES);
        var before = token(null);
        var session = (MockHttpSession) attempt("acteur", PASSWORD, before, 200).getRequest().getSession(false);
        mvc.perform(multipart("/seances/import").file(csv("Time [s],HR\n0,94\n")).session(session)
                .header(before.header(), before.token())).andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(multipart("/seances/import").file(csv("Time [s],HR\n0,94\n")).session(session))
                .andExpect(status().isForbidden());
        assertThat(sessions.count()).isZero();
        var after = token(session);
        assertThat(after.token()).isNotEqualTo(before.token());
        mvc.perform(post("/auth/logout").session(session).header(after.header(), after.token()))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("JSESSIONID", 0));
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized());
    }
    @Test void getLogoutDoesNotInvalidateSessionAndOtherApisRemainClosed() throws Exception {
        account("acteur", OPERATEUR_SUIVI);
        var session = login("acteur");
        mvc.perform(get("/auth/logout").session(session)).andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();
        mvc.perform(get("/executions").session(session)).andExpect(status().isOk());
        for (String path : new String[]{"/login", "/auth/login", "/actuator/env", "/executions/1/inconnue", "/ws/suivi"})
            mvc.perform(get(path).session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/ws/iot").session(session)).andExpect(status().isUnauthorized());
    }
    @Test void disablingAccountRevokesExistingSession() throws Exception {
        var user = account("acteur", OPERATEUR_SUIVI); var session = login("acteur");
        jdbc.update("update cardioview.utilisateur set actif=false where id=?", user.id());
        mvc.perform(get("/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }
    @Test void removingAllRolesRevokesExistingSession() throws Exception {
        var user = account("acteur", OPERATEUR_SUIVI); var session = login("acteur");
        jdbc.update("delete from cardioview.utilisateur_role where utilisateur_id=?", user.id());
        mvc.perform(get("/auth/me").session(session)).andExpect(status().isUnauthorized());
        assertThat(session.isInvalid()).isTrue();
    }
    @Test void roleChangesAreReflectedOnNextRequest() throws Exception {
        var user = account("acteur", OPERATEUR_SUIVI); var session = login("acteur");
        jdbc.update("delete from cardioview.utilisateur_role where utilisateur_id=?", user.id());
        jdbc.update("insert into cardioview.utilisateur_role select ?,id from cardioview.role where code=?", user.id(), RESPONSABLE_DONNEES);
        mvc.perform(get("/auth/me").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value(RESPONSABLE_DONNEES));
    }
    @Test void duplicateLoginsAndUnknownOrDuplicateRolesAreRejected() {
        var user = account("acteur", RESPONSABLE_DONNEES);
        assertThatThrownBy(() -> account("acteur", OPERATEUR_SUIVI)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> account("autre", "ADMIN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jdbc.update("insert into cardioview.role(code) values ('ADMIN')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into cardioview.utilisateur_role select ?, id from cardioview.role where code=?", user.id(), RESPONSABLE_DONNEES))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(users.count()).isEqualTo(1);
    }
    @Test void localProvisioningRejectsWeakOrOversizedPasswordsAndMissingRoles() {
        for (String password : new String[]{"court", " ".repeat(20), "é".repeat(37)})
            assertThatThrownBy(() -> provisioner.create("acteur", "Acteur", password, Set.of(RESPONSABLE_DONNEES)))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> account("acteur")).isInstanceOf(IllegalArgumentException.class);
        assertThat(users.count()).isZero();
    }
}
