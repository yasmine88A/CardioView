package ma.emsi.cardioview.backend.suivi;

import jakarta.servlet.http.HttpSession;
import ma.emsi.cardioview.backend.auth.AccountDetailsService;
import ma.emsi.cardioview.backend.auth.CardioUser;
import ma.emsi.cardioview.backend.auth.SeanceAccess;
import ma.emsi.cardioview.backend.persistence.ExecutionRepository;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static ma.emsi.cardioview.backend.domain.Role.OPERATEUR_SUIVI;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;

@Service
class SuiviAccess {
    private final AccountDetailsService accounts;
    private final ExecutionRepository executions;
    private final SeanceAccess sessions;

    SuiviAccess(AccountDetailsService accounts, ExecutionRepository executions, SeanceAccess sessions) {
        this.accounts = accounts;
        this.executions = executions;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public boolean isAllowed(Subscription subscription) {
        if (!subscription.hasLiveSession()) {
            return false;
        }
        CardioUser current;
        try {
            current = accounts.loadById(subscription.operatorId());
        } catch (UsernameNotFoundException missing) {
            return false;
        }
        current.eraseCredentials();
        if (!current.isEnabled() || !current.getUsername().equals(subscription.login())
                || current.getAuthorities().stream().noneMatch(role -> role.getAuthority().equals("ROLE_" + OPERATEUR_SUIVI))) {
            return false;
        }
        var authentication = UsernamePasswordAuthenticationToken.authenticated(current, null, current.getAuthorities());
        return executions.findByIdAndOperateurId(subscription.executionId(), current.getId())
                .filter(execution -> sessions.isOwner(execution.getSeance().getId(), authentication))
                .isPresent();
    }

    record Subscription(long executionId, long operatorId, String login, HttpSession session, String sessionId) {
        boolean hasLiveSession() {
            try {
                if (!sessionId.equals(session.getId())) {
                    return false;
                }
                int timeout = session.getMaxInactiveInterval();
                if (timeout > 0 && System.currentTimeMillis() - session.getLastAccessedTime() >= timeout * 1_000L) {
                    return false;
                }
                return session.getAttribute(SPRING_SECURITY_CONTEXT_KEY) instanceof SecurityContext context
                        && context.getAuthentication() != null && context.getAuthentication().isAuthenticated()
                        && context.getAuthentication().getPrincipal() instanceof CardioUser user
                        && user.getId() == operatorId && login.equals(user.getUsername());
            } catch (IllegalStateException invalidated) {
                return false;
            }
        }
    }
}
