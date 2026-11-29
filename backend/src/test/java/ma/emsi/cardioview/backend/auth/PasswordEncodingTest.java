package ma.emsi.cardioview.backend.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.cardioview.backend.domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import static org.assertj.core.api.Assertions.*;

class PasswordEncodingTest {
    private final org.springframework.security.crypto.password.PasswordEncoder encoder = new PasswordConfiguration().passwordEncoder();
    @Test void saltedBcryptAndWrongPassword() {
        String password = "Secret-construit-de-test!";
        String hash = encoder.encode(password);
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo(encoder.encode(password));
        assertThat(encoder.matches(password, hash)).isTrue();
        assertThat(encoder.matches("incorrect", hash)).isFalse();
    }
    @Test void longOrMultibytePasswordCannotBeSilentlyTruncated() {
        assertThatThrownBy(() -> encoder.encode("x".repeat(73))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> encoder.encode("é".repeat(37))).isInstanceOf(IllegalArgumentException.class);
        String hash = encoder.encode("é".repeat(36));
        assertThat(encoder.matches("é".repeat(36), hash)).isTrue();
        assertThat(encoder.matches("é".repeat(37), hash)).isFalse();
    }
    @Test void existingBcryptHashesRemainCompatible() {
        String password = "Ancien-hash-de-test!";
        assertThat(encoder.matches(password, new BCryptPasswordEncoder(10).encode(password))).isTrue();
    }
    @Test void entitySerializationNeverContainsPasswordHash() throws Exception {
        String hash = encoder.encode("Secret-construit-de-test!");
        var user = new Utilisateur("Technique", "technique", hash, false);
        String json = new ObjectMapper().writeValueAsString(user);
        assertThat(json).doesNotContain(hash).doesNotContain("passwordHash");
    }
}
