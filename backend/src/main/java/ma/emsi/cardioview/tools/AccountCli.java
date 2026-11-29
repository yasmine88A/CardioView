package ma.emsi.cardioview.tools;

import ma.emsi.cardioview.backend.auth.*;
import ma.emsi.cardioview.backend.domain.Utilisateur;
import ma.emsi.cardioview.backend.persistence.UtilisateurRepository;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class AccountCli {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = UserDetailsServiceAutoConfiguration.class)
    @EntityScan(basePackageClasses = Utilisateur.class)
    @EnableJpaRepositories(basePackageClasses = UtilisateurRepository.class)
    @Import({AccountProvisioner.class, PasswordConfiguration.class})
    public static class LocalConfiguration { }

    public static void main(String[] args) {
        int status = 2;
        char[] secret = null;
        try {
            if (args.length != 3) throw new IllegalArgumentException("Usage : AccountCli <login> <nom> <roles-séparés-par-virgule> ; mot de passe sur stdin.");
            if (System.console() != null) secret = System.console().readPassword("Mot de passe : ");
            else {
                String input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
                if (input != null) secret = input.toCharArray();
            }
            if (secret == null) throw new IllegalArgumentException("Mot de passe absent.");
            try (var context = new SpringApplicationBuilder(LocalConfiguration.class).web(WebApplicationType.NONE)
                    .properties("spring.main.banner-mode=off", "logging.level.root=ERROR", "logging.level.ma.emsi.cardioview=ERROR").run()) {
                var created = context.getBean(AccountProvisioner.class).create(args[0], args[1],
                        java.nio.CharBuffer.wrap(secret), Set.copyOf(Arrays.asList(args[2].split(",", -1))));
                System.out.printf("Compte local créé : %s ; rôles : %s. Aucun secret affiché.%n", created.login(), created.roles());
                status = 0;
            }
        } catch (IllegalArgumentException error) { System.err.println(error.getMessage()); }
        catch (Exception error) { System.err.println("Création du compte impossible ; aucun secret affiché. Vérifiez la base et l'unicité du login."); }
        finally { if (secret != null) Arrays.fill(secret, '\0'); }
        System.exit(status);
    }
}
