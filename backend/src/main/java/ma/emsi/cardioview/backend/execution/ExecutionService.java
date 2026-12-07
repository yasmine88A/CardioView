package ma.emsi.cardioview.backend.execution;

import ma.emsi.cardioview.backend.auth.CardioUser;
import ma.emsi.cardioview.backend.auth.SeanceAccess;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.persistence.*;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Préparation et transitions transactionnelles des exécutions appartenant à l'opérateur. */
@Service
@Transactional
@PreAuthorize("hasRole('OPERATEUR_SUIVI')")
public class ExecutionService {
    private final UtilisateurRepository users;
    private final SeanceRepository sessions;
    private final ConfigurationSimulationRepository configurations;
    private final ExecutionRepository executions;
    private final SeanceAccess access;

    public ExecutionService(UtilisateurRepository users, SeanceRepository sessions,
                            ConfigurationSimulationRepository configurations,
                            ExecutionRepository executions, SeanceAccess access) {
        this.users = users;
        this.sessions = sessions;
        this.configurations = configurations;
        this.executions = executions;
        this.access = access;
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
    public ExecutionView read(Long executionId) {
        Utilisateur operator = currentOperator(false);
        return view(ownedExecution(executionId, operator, false));
    }

    public ExecutionView command(Long executionId, ExecutionCommand command, boolean runtimeAvailable, LocalDateTime now) {
        Utilisateur operator = currentOperator(true);
        Execution execution = ownedExecution(executionId, operator, true);
        if (execution.getMode() != SourceType.SIMULATED) {
            throw new ExecutionConflict("INCOMPATIBLE_EXECUTION_SOURCE",
                    "Cette commande requiert une exécution de simulation.");
        }
        var next = command.apply(execution.snapshot(), now);
        if ((command == ExecutionCommand.PAUSE || command == ExecutionCommand.REPRENDRE) && !runtimeAvailable) {
            throw new ExecutionConflict("EXECUTION_INTERRUPTED",
                    "Le moteur de cette exécution est indisponible. Arrêtez-la pour la terminer.");
        }
        execution.conserverEtat(next);
        return view(execution);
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
        var config = execution.getConfigurationSimulation();
        var parameters = config == null ? null : new SimulationParameters(config.getDureeSecondes(),
                config.getIntervalleSecondes(), config.getScenario(), config.getBpmInitial(), config.getGraine());
        return new ExecutionView(execution.getId(), execution.getSeance().getId(), execution.getOperateur().getId(),
                execution.getMode(), execution.snapshot(), parameters, execution.getSeance().getBilanImport());
    }
}
