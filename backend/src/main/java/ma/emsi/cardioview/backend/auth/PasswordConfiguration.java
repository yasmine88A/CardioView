package ma.emsi.cardioview.backend.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.nio.charset.StandardCharsets;

@Configuration(proxyBeanMethods = false)
public class PasswordConfiguration {
    @Bean
    public PasswordEncoder passwordEncoder() {
        var bcrypt = new BCryptPasswordEncoder(12);
        return new PasswordEncoder() {
            @Override public String encode(CharSequence raw) {
                if (raw == null || raw.toString().getBytes(StandardCharsets.UTF_8).length > 72)
                    throw new IllegalArgumentException("Le mot de passe dépasse 72 octets UTF-8.");
                return bcrypt.encode(raw);
            }
            @Override public boolean matches(CharSequence raw, String encoded) {
                // Pas de troncature BCrypt ni d'erreur 500 pour un mot de passe trop long.
                return raw != null && raw.toString().getBytes(StandardCharsets.UTF_8).length <= 72
                        && bcrypt.matches(raw, encoded);
            }
        };
    }
}
