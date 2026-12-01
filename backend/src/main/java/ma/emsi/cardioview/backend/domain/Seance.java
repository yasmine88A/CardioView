package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import ma.emsi.cardioview.backend.csv.CsvValidationReport;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "seance", schema = "cardioview")
public class Seance {
    @Id @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seance_ids")
    @SequenceGenerator(name = "seance_ids", sequenceName = "seance_seq", schema = "cardioview", allocationSize = 50)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "createur_id", nullable = false)
    private Utilisateur createur;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private SourceType source;
    @Column(name = "date_creation", nullable = false)
    private LocalDateTime dateCreation;
    @Column(name = "nom_fichier", length = 255)
    private String nomFichier;
    @Column(name = "reference_source", length = 1024)
    private String referenceSource;
    @Column(name = "csv_sha256", length = 64)
    private String csvSha256;
    @Column(name = "csv_content", columnDefinition = "bytea")
    private byte[] csvContent;
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "bilan_import", columnDefinition = "jsonb")
    private CsvValidationReport bilanImport;
    @Column(name = "nb_lignes_lues")
    private Long nbLignesLues;
    @Column(name = "nb_lignes_rejetees")
    private Long nbLignesRejetees;
    @Column(name = "nb_mesures")
    private Long nbMesures;
    @OneToMany(mappedBy = "seance")
    private List<Mesure> mesures = new ArrayList<>();

    protected Seance() { }

    public Seance(Utilisateur createur, String filename, String reference, String sha256,
                  byte[] content, CsvValidationReport report) {
        if (!report.canProceed()) { throw new IllegalArgumentException("Le fichier est bloqué."); }
        this.createur = createur;
        this.source = SourceType.IMPORTED;
        this.dateCreation = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        this.nomFichier = filename;
        this.referenceSource = reference;
        this.csvSha256 = sha256;
        this.csvContent = content.clone();
        this.bilanImport = report;
        this.nbLignesLues = report.rowsRead();
        this.nbLignesRejetees = report.rowsRejected();
        this.nbMesures = report.rowsAccepted();
    }

    /** Source artificielle préparée sans fichier CSV ni mesure générée. */
    public static Seance simulee(Utilisateur createur) {
        Seance session = new Seance();
        session.createur = java.util.Objects.requireNonNull(createur, "Créateur obligatoire");
        session.source = SourceType.SIMULATED;
        session.dateCreation = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        session.nbMesures = 0L;
        return session;
    }

    public Long getId() { return id; }
    public Utilisateur getCreateur() { return createur; }
    public SourceType getSource() { return source; }
    public boolean estImportee() { return source == SourceType.IMPORTED; }
    public LocalDateTime getDateCreation() { return dateCreation; }
    public String getNomFichier() { return nomFichier; }
    public String getReferenceSource() { return referenceSource; }
    public String getCsvSha256() { return csvSha256; }
    public byte[] getCsvContent() { return csvContent == null ? null : csvContent.clone(); }
    public CsvValidationReport getBilanImport() { return bilanImport; }
    public Long getNbMesures() { return nbMesures; }
}
