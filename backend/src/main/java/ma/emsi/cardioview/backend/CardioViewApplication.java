package ma.emsi.cardioview.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

// Aucun compte automatique : l'authentification métier sera réalisée à une étape validée.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class CardioViewApplication {
    public static void main(String[] args) {
        SpringApplication.run(CardioViewApplication.class, args);
    }
}
