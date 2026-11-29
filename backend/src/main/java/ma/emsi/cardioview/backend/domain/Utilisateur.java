package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;

/** Identité du créateur ; aucun mécanisme de connexion ou rôle n'est implémenté ici. */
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

    protected Utilisateur() { }

    public Utilisateur(String nom, String login, String passwordHash, boolean actif) {
        this.nom = nom;
        this.login = login;
        this.passwordHash = passwordHash;
        this.actif = actif;
    }

    public Long getId() { return id; }
    public String getNom() { return nom; }
    public String getLogin() { return login; }
    public boolean isActif() { return actif; }
}
