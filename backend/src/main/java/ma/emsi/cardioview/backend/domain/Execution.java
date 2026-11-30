package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Objects;

/** État persistant d'un lancement ; les commandes de pilotage seront traitées ultérieurement. */
@Entity
@Table(name = "execution", schema = "cardioview")
public class Execution {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seance_id", nullable = false)
    private Seance seance;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operateur_id", nullable = false)
    private Utilisateur operateur;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private SourceType mode;
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "configuration_simulation_id", unique = true)
    private ConfigurationSimulation configurationSimulation;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private EtatExecution etat;
    @Column(name = "position_courante", nullable = false)
    private int positionCourante;
    @Column(name = "date_debut")
    private LocalDateTime dateDebut;
    @Column(name = "date_fin")
    private LocalDateTime dateFin;

    protected Execution() { }

    public Execution(Seance seance, Utilisateur operateur, ConfigurationSimulation configurationSimulation) {
        this.seance = Objects.requireNonNull(seance, "Séance obligatoire");
        this.operateur = Objects.requireNonNull(operateur, "Opérateur obligatoire");
        this.mode = Objects.requireNonNull(seance.getSource(), "Source obligatoire");
        if ((mode == SourceType.SIMULATED) != (configurationSimulation != null)) {
            throw new IllegalArgumentException("Une configuration est requise uniquement en mode simulé.");
        }
        this.configurationSimulation = configurationSimulation;
        this.etat = EtatExecution.PREPARED;
        this.positionCourante = 0;
    }

    public Long getId() { return id; }
    public Seance getSeance() { return seance; }
    public Utilisateur getOperateur() { return operateur; }
    public SourceType getMode() { return mode; }
    public ConfigurationSimulation getConfigurationSimulation() { return configurationSimulation; }
    public EtatExecution getEtat() { return etat; }
    public int getPositionCourante() { return positionCourante; }
    public LocalDateTime getDateDebut() { return dateDebut; }
    public LocalDateTime getDateFin() { return dateFin; }
}
