package ma.emsi.cardioview.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import ma.emsi.cardioview.backend.csv.CsvValidationService;
import ma.emsi.cardioview.backend.domain.Seance;
import ma.emsi.cardioview.backend.importation.*;
import ma.emsi.cardioview.backend.persistence.SeanceRepository;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Configuration séparée du serveur : pas de SecurityConfig web ni de port HTTP. */
public final class CsvImportCli {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = Seance.class)
    @EnableJpaRepositories(basePackageClasses = SeanceRepository.class)
    @Import({CsvValidationService.class, CsvImportService.class, ImportTransactionService.class})
    public static class ImportConfiguration { }

    public static void main(String[] args) {
        PrintStream output = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream errors = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        int status = 2;
        CsvImportReceipt receipt = null;
        if (args.length != 3) {
            errors.println("Usage : CsvImportCli <fichier.csv> <recu.json> <reference-source>");
            System.exit(status);
        }
        try {
            Path source = Path.of(args[0]).toRealPath();
            Path destination = Path.of(args[1]).toFile().getCanonicalFile().toPath();
            if (source.equals(destination) || (Files.exists(destination) && Files.isSameFile(source, destination))) {
                throw new IllegalArgumentException("Le reçu ne peut pas écraser le fichier source.");
            }
            try (var context = new SpringApplicationBuilder(ImportConfiguration.class)
                    .web(WebApplicationType.NONE)
                    .properties("spring.main.banner-mode=off", "logging.level.root=WARN").run()) {
                try (var input = Files.newInputStream(source)) {
                    receipt = context.getBean(CsvImportService.class).importLocalCsv(input,
                            source.getFileName().toString(), args[2]);
                }
                Files.createDirectories(destination.getParent());
                String json = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(receipt) + "\n";
                Files.writeString(destination, json, StandardCharsets.UTF_8);
                output.printf("%s : séance %s ; %d mesure(s) insérée(s). Reçu : %s%n",
                        receipt.status(), receipt.seanceId(), receipt.rowsInserted(), destination);
                status = receipt.status() == CsvImportReceipt.Status.REJECTED ? 1 : 0;
            }
        } catch (Exception error) {
            status = 2;
            if (receipt != null && receipt.status() != CsvImportReceipt.Status.REJECTED) {
                errors.println("La séance " + receipt.seanceId() + " est présente en base ; erreur après l'opération : " + error.getMessage());
            } else {
                errors.println("Import non terminé : " + error.getMessage());
            }
        }
        System.exit(status);
    }
}
