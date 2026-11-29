package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Collection;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import com.fasterxml.jackson.annotation.JsonIgnore;

/** Identité métier ; les permissions sont appliquées par la couche de sécurité. */
@Entity
@Table(name = "utilisateur", schema = "cardioview")
public class Utilisateur {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 120)
    private String nom;
    @Column(nullable = false, length = 80)
    private String login;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    @Column(nullable = false)
    private boolean actif;
    @OneToMany(mappedBy = "createur")
    private List<Seance> seances = new ArrayList<>();
    @ManyToMany
    @JoinTable(name = "utilisateur_role", schema = "cardioview",
            joinColumns = @JoinColumn(name = "utilisateur_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id"))
    private Set<Role> roles = new HashSet<>();

    protected Utilisateur() { }

    public Utilisateur(String nom, String login, String passwordHash, boolean actif) {
        this(nom, login, passwordHash, actif, Set.of());
    }
    public Utilisateur(String nom, String login, String passwordHash, boolean actif, Collection<Role> roles) {
        if (actif && roles.isEmpty()) throw new IllegalArgumentException("Un compte actif doit posséder au moins un rôle.");
        this.nom = nom;
        this.login = login;
        this.passwordHash = passwordHash;
        this.actif = actif;
        this.roles.addAll(roles);
    }

    public Long getId() { return id; }
    public String getNom() { return nom; }
    public String getLogin() { return login; }
    public boolean isActif() { return actif; }
    @JsonIgnore public String getPasswordHash() { return passwordHash; }
    public Set<Role> getRoles() { return Collections.unmodifiableSet(roles); }
    public boolean possedeRole(String code) { return roles.stream().anyMatch(role -> role.getCode().equals(code)); }
}
