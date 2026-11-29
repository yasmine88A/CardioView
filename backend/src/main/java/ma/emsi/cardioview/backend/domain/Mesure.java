package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import ma.emsi.cardioview.backend.csv.ValidatedCsvRow;
import java.math.BigDecimal;

@Entity
@Table(name = "mesure", schema = "cardioview")
public class Mesure {
    @Id @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "mesure_ids")
    @SequenceGenerator(name = "mesure_ids", sequenceName = "mesure_seq", schema = "cardioview", allocationSize = 50)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seance_id", nullable = false)
    private Seance seance;
    @Column(name = "index_mesure", nullable = false)
    private int indexMesure;
    @Column(name = "elapsed_seconds", nullable = false, columnDefinition = "numeric")
    private BigDecimal elapsedSeconds;
    @Column(nullable = false, columnDefinition = "numeric")
    private BigDecimal bpm;
    @Column(nullable = false, length = 20)
    private String qualite;
    @Column(name = "csv_line_number", nullable = false)
    private long csvLineNumber;

    protected Mesure() { }

    public Mesure(Seance seance, ValidatedCsvRow row) {
        this.seance = seance;
        this.indexMesure = Math.toIntExact(row.sourceIndex());
        this.elapsedSeconds = row.elapsedSeconds();
        this.bpm = row.bpm();
        this.qualite = "VALIDATED"; // Validation technique, aucune qualification clinique.
        this.csvLineNumber = row.line();
    }

    public Long getId() { return id; }
    public int getIndexMesure() { return indexMesure; }
    public BigDecimal getElapsedSeconds() { return elapsedSeconds; }
    public BigDecimal getBpm() { return bpm; }
    public String getQualite() { return qualite; }
    public long getCsvLineNumber() { return csvLineNumber; }
}
