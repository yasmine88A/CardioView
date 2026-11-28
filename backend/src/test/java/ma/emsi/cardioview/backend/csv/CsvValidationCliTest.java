package ma.emsi.cardioview.backend.csv;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CsvValidationCliTest {
    @TempDir
    Path directory;

    private record Output(int exitCode, String stdout, String stderr) {
    }

    private Output run(String... arguments) throws Exception {
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        int status = CsvValidationCli.run(arguments,
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        return new Output(status, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    @Test
    void validFileProducesJsonWithoutChangingSource() throws Exception {
        Path source = directory.resolve("input.csv");
        Files.writeString(source, "Time [s],HR\n0,94\n1,\n");
        byte[] original = Files.readAllBytes(source);
        Output output = run(source.toString());
        assertThat(output.exitCode()).isZero();
        JsonNode report = new ObjectMapper().readTree(output.stdout());
        assertThat(report.path("rowsRead").asInt()).isEqualTo(2);
        assertThat(report.path("rowsAccepted").asInt()).isEqualTo(1);
        assertThat(report.path("rowsRejected").asInt()).isEqualTo(1);
        assertThat(report.path("canProceed").asBoolean()).isTrue();
        assertThat(Files.readAllBytes(source)).isEqualTo(original);
    }

    @Test
    void blockedFileProducesReportWithExitOne() throws Exception {
        Path source = directory.resolve("invalid.csv");
        Files.writeString(source, "Time [s],PULSE\n0,93\n");
        Path destination = directory.resolve("reports/bilan.json");
        Output output = run(source.toString(), "--output", destination.toString());
        assertThat(output.exitCode()).isEqualTo(1);
        JsonNode report = new ObjectMapper().readTree(Files.readString(destination));
        assertThat(report.path("canProceed").asBoolean()).isFalse();
        assertThat(report.path("blockingErrors").get(0).path("code").asText()).isEqualTo("MISSING_COLUMN");
    }

    @Test
    void missingFileAndInvalidArgumentsReturnExitTwo() throws Exception {
        assertThat(run().exitCode()).isEqualTo(2);
        assertThat(run("file", "--bad", "value").exitCode()).isEqualTo(2);
        assertThat(run(directory.resolve("missing.csv").toString()).exitCode()).isEqualTo(2);
    }

    @Test
    void reportCannotOverwriteInputEvenThroughRelativePath() throws Exception {
        Path source = directory.resolve("input.csv");
        Files.writeString(source, "Time [s],HR\n0,94\n");
        byte[] original = Files.readAllBytes(source);
        Output output = run(source.toString(), "--output", directory.resolve("./input.csv").toString());
        assertThat(output.exitCode()).isEqualTo(2);
        assertThat(Files.readAllBytes(source)).isEqualTo(original);
    }
}
