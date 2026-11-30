package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Objects;

/** Stockage d'une réponse de modèle ; aucun calcul ARIMA/XGBoost n'est implémenté ici. */
@Entity
@Table(name = "resultat_modele", schema = "cardioview")
public class ResultatModele {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "execution_id", nullable = false)
    private Execution execution;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private TypeModele modele;
    @Column(length = 100)
    private String version;
    @Column(name = "instant_reference", nullable = false)
    private LocalDateTime instantReference;
    @Column(name = "horizon_secondes", nullable = false)
    private int horizonSecondes;
    @Column(name = "valeur_predite", columnDefinition = "numeric")
    private BigDecimal valeurPredite;
    @Column(name = "classe_predite", length = 40)
    private String classePredite;
    @Column(nullable = false, length = 40)
    private String statut;

    protected ResultatModele() { }

    public ResultatModele(Execution execution, TypeModele modele, String version,
                          LocalDateTime instantReference, int horizonSecondes,
                          BigDecimal valeurPredite, String classePredite, String statut) {
        this.execution = Objects.requireNonNull(execution, "Exécution obligatoire");
        this.modele = Objects.requireNonNull(modele, "Modèle obligatoire");
        this.instantReference = Objects.requireNonNull(instantReference, "Instant obligatoire");
        if (horizonSecondes <= 0 || (valeurPredite != null && valeurPredite.signum() <= 0)
                || (modele == TypeModele.ARIMA && classePredite != null)
                || (modele == TypeModele.XGBOOST && valeurPredite != null)) {
            throw new IllegalArgumentException("Horizon ou sortie du modèle invalide.");
        }
        this.version = texte(version, 100, false);
        this.horizonSecondes = horizonSecondes;
        this.valeurPredite = valeurPredite;
        this.classePredite = texte(classePredite, 40, false);
        this.statut = texte(statut, 40, true);
    }

    private static String texte(String value, int max, boolean required) {
        if (value == null && !required) { return null; }
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException("Métadonnée de résultat invalide.");
        }
        return value;
    }

    public Long getId() { return id; }
    public Execution getExecution() { return execution; }
    public TypeModele getModele() { return modele; }
    public String getVersion() { return version; }
    public LocalDateTime getInstantReference() { return instantReference; }
    public int getHorizonSecondes() { return horizonSecondes; }
    public BigDecimal getValeurPredite() { return valeurPredite; }
    public String getClassePredite() { return classePredite; }
    public String getStatut() { return statut; }
}
