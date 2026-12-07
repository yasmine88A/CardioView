package ma.emsi.cardioview.backend.support;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class IsolatedPostgresTest {
    private final String previous = System.getProperty("cardioview.test.port");
    @AfterEach void restoreProperty() {
        if (previous == null) System.clearProperty("cardioview.test.port");
        else System.setProperty("cardioview.test.port", previous);
    }

    @ParameterizedTest
    @ValueSource(strings = {"55432", "55434", "55433", "55439", "55441", "5432", "0", "65536", "invalid"})
    void rejectsUnsafeTargetBeforeAnyConnection(String port) {
        System.setProperty("cardioview.test.port", port);
        assertThatThrownBy(() -> IsolatedPostgres.jdbcUrl("cardioview_test_c3_20", 55438))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void targetsOnlyExplicitLoopbackTestDatabase() {
        System.setProperty("cardioview.test.port", "55438");
        assertThat(IsolatedPostgres.jdbcUrl("cardioview_test_c3_20", 55435))
                .isEqualTo("jdbc:postgresql://127.0.0.1:55438/cardioview_test_c3_20");
    }

    @Test void rejectsUnexpectedDatabaseNames() {
        System.setProperty("cardioview.test.port", "55438");
        assertThatThrownBy(() -> IsolatedPostgres.jdbcUrl("cardioview", 55438))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsolatedPostgres.jdbcUrl("cardioview_test_a;drop schema cardioview", 55438))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
