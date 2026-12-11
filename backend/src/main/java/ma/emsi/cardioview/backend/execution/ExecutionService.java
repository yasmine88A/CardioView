package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.auth.CardioUser;
import ma.emsi.cardioview.backend.auth.SeanceAccess;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.iot.IotGateway;
import ma.emsi.cardioview.backend.persistence.*;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Préparation et transitions transactionnelles des exécutions appartenant à l'opérateur. */
@Service
@Transactional
@PreAuthorize("hasRole('OPERATEUR_SUIVI')")
public class ExecutionService {
    public static final int ANALYSIS_WINDOW = 60;

    private final UtilisateurRepository users;
    private final SeanceRepository sessions;
    private final ConfigurationSimulationRepository configurations;
    private final ExecutionRepository executions;
    private final SeanceAccess access;
    private final ImportedReplay replays;
    private final IotGateway iot;
    private final MesureRepository measures;

    public ExecutionService(UtilisateurRepository users, SeanceRepository sessions,
                            ConfigurationSimulationRepository configurations,
                            ExecutionRepository executions, SeanceAccess access, ImportedReplay replays, IotGateway iot,
                            MesureRepository measures) {
        this.users = users;
        this.sessions = sessions;
        this.configurations = configurations;
        this.executions = executions;
        this.access = access;
        this.replays = replays;
        this.iot = iot;
        this.measures = measures;
    }

    public ExecutionView prepareSimulation(SimulationParameters parameters) {
        Utilisateur operator = currentOperator(true);
        if (parameters == null || parameters.scenario() == null || parameters.bpmInitial() == null) { throw new IllegalArgumentException("Paramètres obligatoires."); }
        // Valider avant la première écriture ; aucune limite clinique ou génération de points.
        var configuration = new ConfigurationSimulation(parameters.dureeSecondes(),
                parameters.intervalleSecondes(), parameters.scenario(), parameters.bpmInitial(), parameters.graine());
        Seance session = sessions.saveAndFlush(Seance.simulee(operator));
        configurations.saveAndFlush(configuration);
        Execution execution = executions.saveAndFlush(new Execution(session, operator, configuration));
        return view(execution);
    }

    public ExecutionView prepareImportedExecution(Long seanceId) {
        Utilisateur operator = currentOperator(true);
        access.requireSuiviAccess(seanceId);
        Seance session = sessions.findById(seanceId).orElseThrow(ExecutionService::denied);
        if (!session.estImportee()) {
            throw new IncompatibleSessionSource();
        }
        // La séance, son bilan et ses mesures restent partagés et inchangés.
        return view(executions.saveAndFlush(new Execution(session, operator, null)));
    }

    @Transactional(readOnly = true)
    public ExecutionPage list(SourceType source, Long seanceId, int page, int size) {
        var operator = currentOperator(false);
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Pagination invalide.");
        }
        if (seanceId != null && seanceId <= 0) {
            throw new IllegalArgumentException("Identifiant de séance invalide.");
        }
        var rows = executions.listOwned(operator.getId(), source == null ? null : source.name(),
                seanceId, size + 1, (long) page * size);
        var content = rows.stream().limit(size).map(row -> new ExecutionItem(
                row.getId(), row.getSeanceId(), row.getNomFichier(), SourceType.valueOf(row.getSource()),
                EtatExecution.valueOf(row.getEtat()), row.getPositionCourante(),
                row.getDateCreationSeance().toInstant(ZoneOffset.UTC))).toList();
        return new ExecutionPage(content, page, size, rows.size() > size);
    }

    public record ExecutionPage(List<ExecutionItem> content, int page, int size, boolean hasNext) { }

    public record ExecutionItem(long id, long seanceId, String nomFichier, SourceType source, EtatExecution etat,
                                int positionCourante, Instant dateCreationSeance) { }

    @Transactional(readOnly = true)
    public ExecutionView read(Long executionId) {
        Utilisateur operator = currentOperator(false);
        Execution execution = ownedExecution(executionId, operator, false);
        var latest = execution.getMode() == SourceType.IMPORTED
                ? replays.latest(execution.getSeance().getId(), execution.getPositionCourante()).orElse(null)
                : null;
        return view(execution, latest);
    }

    @Transactional(readOnly = true)
    public ExecutionMeasurements readMeasurements(long id, int afterPosition, int limit) {
        var execution = ownedExecution(id, currentOperator(false), false);
        var state = execution.snapshot();
        int committedPosition = state.positionCourante();
        if (afterPosition < 0 || afterPosition > committedPosition || limit < 1 || limit > 250) {
            throw new IllegalArgumentException("Curseur de mesure ou taille de page invalide.");
        }
        int through = afterPosition + Math.min(limit, committedPosition - afterPosition);
        var source = execution.getMode();
        if (through == afterPosition) {
            return new ExecutionMeasurements(id, source, state.etat(), committedPosition, through, List.of());
        }
        return new ExecutionMeasurements(id, source, state.etat(), committedPosition, through,
                committedPoints(execution, afterPosition, through));
    }

    public record AnalysisWindow(long executionId, long seanceId, SourceType source, int position,
                                 LocalDateTime startedAt, List<ExecutionMeasurements.Point> points) { }

    @Transactional(readOnly = true)
    public AnalysisWindow readAnalysisWindow(long id) {
        var execution = ownedExecution(id, currentOperator(false), false);
        var state = execution.snapshot();
        int position = state.positionCourante();
        var points = position == 0 ? List.<ExecutionMeasurements.Point>of()
                : committedPoints(execution, Math.max(0, position - ANALYSIS_WINDOW), position);
        return new AnalysisWindow(id, execution.getSeance().getId(), execution.getMode(),
                position, state.dateDebut(), points);
    }

    public record BpmObservation(int position, int index, BigDecimal elapsedSeconds, BigDecimal bpm, String quality) { }

    public record SurveillanceWindow(long executionId, long seanceId, SourceType source, int position,
                                     List<BpmObservation> observations) { }

    @Transactional(readOnly = true)
    public SurveillanceWindow readSurveillanceWindow(long id) {
        var execution = ownedExecution(id, currentOperator(false), false);
        int position = execution.snapshot().positionCourante();
        var observations = position == 0 ? List.<BpmObservation>of()
                : committedRows(execution, Math.max(0, position - 2), position).stream()
                        .map(point -> new BpmObservation(point.position(), point.row().getIndexMesure(),
                                point.row().getElapsedSeconds(), point.row().getBpm(), point.row().getQualite()))
                        .toList();
        return new SurveillanceWindow(id, execution.getSeance().getId(), execution.getMode(), position, observations);
    }

    private List<ExecutionMeasurements.Point> committedPoints(Execution execution, int afterPosition, int through) {
        return committedRows(execution, afterPosition, through).stream()
                .map(point -> new ExecutionMeasurements.Point(point.position(), point.row().getIndexMesure(),
                        point.row().getElapsedSeconds(), point.row().getBpm()))
                .toList();
    }

    private record PositionedMeasure(int position, Mesure row) { }

    private List<PositionedMeasure> committedRows(Execution execution, int afterPosition, int through) {
        boolean imported = execution.getMode() == SourceType.IMPORTED;
        var rows = imported
                ? measures.importedPlaybackWindow(execution.getSeance().getId(), afterPosition, through - afterPosition)
                : measures.simulatedPlaybackWindow(execution.getId(), afterPosition, through);
        var points = new ArrayList<PositionedMeasure>(rows.size());
        int importedPosition = afterPosition;
        for (Mesure row : rows) {
            int position = imported ? ++importedPosition : row.getIndexMesure() + 1;
            points.add(new PositionedMeasure(position, row));
        }
        return points;
    }

    record CommandResult(ExecutionView view, ExecutionTimeline timeline) { }

    public CommandResult command(Long executionId, ExecutionCommand command, boolean runtimeAvailable, LocalDateTime now) {
        Utilisateur operator = currentOperator(true);
        Execution execution = ownedExecution(executionId, operator, true);
        var current = execution.snapshot();
        var next = command.apply(current, now);
        boolean imported = execution.getMode() == SourceType.IMPORTED;
        if (!imported && !runtimeAvailable && (command == ExecutionCommand.PAUSE || command == ExecutionCommand.REPRENDRE)) {
            throw new ExecutionConflict("EXECUTION_INTERRUPTED",
                    "Le moteur de cette exécution est indisponible. Arrêtez-la pour la terminer.");
        }

        ExecutionTimeline timeline = null;
        if (command == ExecutionCommand.DEMARRER || (command == ExecutionCommand.REPRENDRE && !runtimeAvailable)) {
            long sessionId = execution.getSeance().getId();
            timeline = imported ? replays.open(sessionId, current.positionCourante())
                    : new SimulationTimeline(sessionId, executionId, execution.getConfigurationSimulation(), iot.requireLink());
        }
        execution.conserverEtat(next);
        return new CommandResult(view(execution), timeline);
    }

    /** Sauvegarde d'un instantané interne avec contrôle de l'état attendu. */
    public ExecutionView saveState(Long executionId, ExecutionSnapshot expected, ExecutionSnapshot next) {
        Utilisateur operator = currentOperator(true);
        Execution execution = ownedExecution(executionId, operator, true);
        if (expected == null || next == null) { throw new IllegalArgumentException("Instantanes obligatoires."); }
        // Verrou SQL + état attendu : une écriture concurrente ne remplace pas un état plus récent.
        if (!execution.snapshot().equals(expected)) {
            throw new ObjectOptimisticLockingFailureException(Execution.class, executionId);
        }
        execution.conserverEtat(next);
        executions.flush();
        return view(execution);
    }

    private Execution ownedExecution(Long id, Utilisateur operator, boolean lock) {
        if (id == null) { throw denied(); }
        Execution execution = (lock ? executions.lockOwned(id, operator.getId())
                : executions.findByIdAndOperateurId(id, operator.getId())).orElseThrow(ExecutionService::denied);
        access.requireSuiviAccess(execution.getSeance().getId());
        return execution;
    }

    private Utilisateur currentOperator(boolean lock) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CardioUser principal) || !principal.isEnabled()) {
            throw denied();
        }
        Utilisateur operator = (lock ? users.lockById(principal.getId())
                : users.findForAuthenticationById(principal.getId())).orElseThrow(ExecutionService::denied);
        // Vérifier aussi le compte réel : une session ancienne peut contenir des rôles périmés.
        if (!operator.isActif() || !operator.possedeRole(Role.OPERATEUR_SUIVI)
                || !operator.getLogin().equals(principal.getUsername())) { throw denied(); }
        return operator;
    }

    public static final class IncompatibleSessionSource extends IllegalArgumentException {
        public IncompatibleSessionSource() { super("La séance sélectionnée doit être importée."); }
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Accès à cette séance ou exécution refusé.");
    }

    private ExecutionView view(Execution execution) {
        return view(execution, null);
    }

    private ExecutionView view(Execution execution, ReplayMeasurement latest) {
        var config = execution.getConfigurationSimulation();
        var parameters = config == null ? null : new SimulationParameters(config.getDureeSecondes(),
                config.getIntervalleSecondes(), config.getScenario(), config.getBpmInitial(), config.getGraine());
        return new ExecutionView(execution.getId(), execution.getSeance().getId(), execution.getOperateur().getId(),
                execution.getMode(), execution.snapshot(), parameters, execution.getSeance().getBilanImport(), latest);
    }
}
