package ma.emsi.cardioview.backend.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.Objects;

@Entity
@Table(name = "configuration_simulation", schema = "cardioview")
public class ConfigurationSimulation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "duree_secondes", nullable = false)
    private int dureeSecondes;
    @Column(name = "intervalle_secondes", nullable = false)
    private int intervalleSecondes;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 16)
    private ScenarioSimulation scenario;
    @Column(name = "bpm_initial", nullable = false, columnDefinition = "numeric")
    private BigDecimal bpmInitial;
    private Long graine;

    protected ConfigurationSimulation() { }

    public ConfigurationSimulation(int dureeSecondes, int intervalleSecondes,
                                   ScenarioSimulation scenario, BigDecimal bpmInitial, Long graine) {
        if (dureeSecondes <= 0 || intervalleSecondes <= 0
                || Objects.requireNonNull(bpmInitial, "BPM initial obligatoire").signum() <= 0) {
            throw new IllegalArgumentException("Durée, intervalle et BPM initial doivent être positifs.");
        }
        this.dureeSecondes = dureeSecondes;
        this.intervalleSecondes = intervalleSecondes;
        this.scenario = Objects.requireNonNull(scenario, "Scénario obligatoire");
        this.bpmInitial = bpmInitial;
        this.graine = graine;
    }

    public Long getId() { return id; }
    public int getDureeSecondes() { return dureeSecondes; }
    public int getIntervalleSecondes() { return intervalleSecondes; }
    public ScenarioSimulation getScenario() { return scenario; }
    public BigDecimal getBpmInitial() { return bpmInitial; }
    public Long getGraine() { return graine; }
}
