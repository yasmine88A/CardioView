package ma.emsi.cardioview.backend.csv;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class CsvReferenceFileTest {
    @Test
    @EnabledIfSystemProperty(named = "cardioview.csv", matches = ".+")
    void matchesTheRealFileAndTheValidatedC305Audit() throws Exception {
        Path source = Path.of(System.getProperty("cardioview.csv"));
        Path auditPath = Path.of(System.getProperty("basedir")).getParent().resolve("docs/audits/c3-05-bidmc01.json");
        var audit = new ObjectMapper().readTree(Files.readString(auditPath));
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)));
        assertThat(hash).isEqualTo(audit.path("source").path("sha256").asText());
        CsvValidationResult result;
        try (var input = Files.newInputStream(source)) {
            result = new CsvValidationService().validate(input);
        }
        assertThat(result.report().canProceed()).isTrue();
        assertThat(result.report().allRowsRead()).isTrue();
        assertThat(result.report().rowsRead()).isEqualTo(audit.path("rows").path("read").asLong());
        assertThat(result.report().rowsAccepted()).isEqualTo(481);
        assertThat(result.report().rowsRejected()).isZero();
        assertThat(result.report().blockingErrors()).isEmpty();
        assertThat(result.report().warnings()).isEmpty();
        assertThat(result.acceptedRows().getFirst().elapsedSeconds()).isEqualByComparingTo("0");
        assertThat(result.acceptedRows().getFirst().bpm()).isEqualByComparingTo("94");
        assertThat(result.acceptedRows().getLast().elapsedSeconds()).isEqualByComparingTo("480");
        assertThat(result.acceptedRows().getLast().bpm()).isEqualByComparingTo("90");
    }
}
