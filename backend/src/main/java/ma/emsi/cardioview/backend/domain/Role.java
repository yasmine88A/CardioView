package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.util.Set;

@Entity
@Table(name = "role", schema = "cardioview")
public class Role {
    public static final String RESPONSABLE_DONNEES = "RESPONSABLE_DONNEES";
    public static final String OPERATEUR_SUIVI = "OPERATEUR_SUIVI";
    public static final Set<String> CODES = Set.of(RESPONSABLE_DONNEES, OPERATEUR_SUIVI);
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 40)
    private String code;
    protected Role() { }
    public Role(String code) {
        if (!CODES.contains(code)) throw new IllegalArgumentException("Rôle inconnu.");
        this.code = code;
    }
    public Long getId() { return id; }
    public String getCode() { return code; }
}
