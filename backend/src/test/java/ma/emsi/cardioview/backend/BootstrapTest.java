package ma.emsi.cardioview.backend;

import ma.emsi.cardioview.backend.csv.CsvValidationService;
import ma.emsi.cardioview.backend.importation.ImportTransactionService;
import ma.emsi.cardioview.backend.persistence.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BootstrapTest {
    @MockitoBean
    private ImportTransactionService transactionService;
    @MockitoBean private UtilisateurRepository users;
    @MockitoBean private SeanceRepository sessions;
    @MockitoBean private RoleRepository roles;
    @MockitoBean private ExecutionRepository executions;
    @MockitoBean private ResultatModeleRepository modelResults;
    @MockitoBean private org.springframework.transaction.support.TransactionTemplate transaction;
    @MockitoBean private MesureRepository measures;
    @MockitoBean private ConfigurationSimulationRepository configurations;
    @Autowired
    private MockMvc mvc;

    @Autowired
    private CsvValidationService csvValidationService;

    @Test
    void csvValidationIsAvailableWithoutDatabase() {
        var result = csvValidationService.validate(new ByteArrayInputStream(
                "Time [s],HR\n0,94\n".getBytes(StandardCharsets.UTF_8)));
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().rowsAccepted()).isEqualTo(1);
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void futureBusinessRoutesAreClosed() throws Exception {
        mvc.perform(get("/seances")).andExpect(status().isUnauthorized());
    }

    @Test
    void noGeneratedLoginPageIsExposed() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isUnauthorized());
    }
}
