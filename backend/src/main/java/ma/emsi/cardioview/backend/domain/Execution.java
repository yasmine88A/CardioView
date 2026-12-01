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

    public ExecutionSnapshot snapshot() {
        return new ExecutionSnapshot(etat, positionCourante, dateDebut, dateFin);
    }

    /** Contrôle d'intégrité d'un état à stocker, sans exécuter de commande ni avancer le curseur. */
    public void conserverEtat(ExecutionSnapshot next) {
        Objects.requireNonNull(next, "État obligatoire");
        ExecutionSnapshot current = snapshot();
        boolean terminal = etat == EtatExecution.STOPPED || etat == EtatExecution.FINISHED;
        boolean allowed = etat == next.etat()
                || (etat == EtatExecution.PREPARED && next.etat() == EtatExecution.RUNNING)
                || (etat == EtatExecution.RUNNING && next.etat() != EtatExecution.PREPARED)
                || (etat == EtatExecution.PAUSED && (next.etat() == EtatExecution.RUNNING
                    || next.etat() == EtatExecution.STOPPED || next.etat() == EtatExecution.FINISHED));
        if (!allowed || (terminal && !current.equals(next))
                || next.positionCourante() < positionCourante
                || ((etat == EtatExecution.PAUSED || next.etat() == EtatExecution.PAUSED)
                    && next.positionCourante() != positionCourante)
                || (dateDebut != null && !dateDebut.equals(next.dateDebut()))) {
            throw new IllegalArgumentException("L'instantané ne respecte pas l'état, la position ou les dates conservés.");
        }
        etat = next.etat();
        positionCourante = next.positionCourante();
        dateDebut = next.dateDebut();
        dateFin = next.dateFin();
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
