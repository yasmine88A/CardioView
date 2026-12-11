package ma.emsi.cardioview.backend.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import java.util.Set;

/** Test uniquement : cible locale explicitement isolée, validée avant l'initialisation Flyway. */
public final class IsolatedPostgres {
    private IsolatedPostgres() { }

    public static String jdbcUrl(String database, int defaultPort) {
        int port;
        try { port = Integer.parseInt(System.getProperty("cardioview.test.port", Integer.toString(defaultPort))); }
        catch (NumberFormatException error) { throw new IllegalArgumentException("Port de test invalide."); }
        if (!Set.of(55435, 55437, 55438, 55446).contains(port)) {
            throw new IllegalArgumentException("Port non réservé aux tests isolés.");
        }
        if (!database.equals("postgres") && !database.matches("cardioview_test_[a-z0-9_]+")) {
            throw new IllegalArgumentException("Base non réservée aux tests.");
        }
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + database;
    }

    public static void configure(DynamicPropertyRegistry properties, String database, int defaultPort) {
        if (!database.startsWith("cardioview_test_")) { throw new IllegalArgumentException("Base de test requise."); }
        String url = jdbcUrl(database, defaultPort);
        String password = System.getenv("POSTGRES_PASSWORD");
        if (password == null || password.isBlank()) { throw new IllegalStateException("POSTGRES_PASSWORD requis."); }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> "cardioview");
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.url", () -> url);
        properties.add("spring.flyway.user", () -> "cardioview");
        properties.add("spring.flyway.password", () -> password);
    }
}
