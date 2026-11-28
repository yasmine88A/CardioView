package ma.emsi.cardioview.backend.csv;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exécute exactement le service de production, sans démarrer Spring ou PostgreSQL. */
public final class CsvValidationCli {
    private CsvValidationCli() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream output, PrintStream errors) {
        if (args.length != 1 && (args.length != 3 || !"--output".equals(args[1]))) {
            errors.println("Usage : CsvValidationCli <fichier.csv> [--output <bilan.json>]");
            return 2;
        }
        try {
            Path source = Path.of(args[0]).toRealPath();
            Path destination = args.length == 3 ? Path.of(args[2]).toFile().getCanonicalFile().toPath() : null;
            if (destination != null && (source.equals(destination)
                    || (Files.exists(destination) && Files.isSameFile(source, destination)))) {
                errors.println("Le bilan ne peut pas écraser le CSV source.");
                return 2;
            }
            CsvValidationResult result;
            try (var input = Files.newInputStream(source)) {
                result = new CsvValidationService().validate(input);
            }
            String json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(result.report()) + "\n";
            if (destination == null) {
                output.write(json.getBytes(StandardCharsets.UTF_8));
            } else {
                Files.createDirectories(destination.getParent());
                Files.writeString(destination, json, StandardCharsets.UTF_8);
                var report = result.report();
                output.printf("Validation seule : %d lignes lues, %d candidates acceptées, %d rejetées, %d erreur(s) bloquante(s).%n",
                        report.rowsRead(), report.rowsAccepted(), report.rowsRejected(), report.blockingErrors().size());
                output.println("Bilan JSON : " + destination);
            }
            return result.report().canProceed() ? 0 : 1;
        } catch (IOException | IllegalArgumentException error) {
            errors.println("Validation impossible : " + error.getMessage());
            return 2;
        }
    }
}
