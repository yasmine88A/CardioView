package ma.emsi.cardioview.backend.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Relit actif/rôles : une session ne garde pas des droits révoqués en base. */
public final class ActiveAccountFilter extends OncePerRequestFilter {
    private final AccountDetailsService accounts;
    private final SecurityResponses responses;
    public ActiveAccountFilter(AccountDetailsService accounts, SecurityResponses responses) {
        this.accounts = accounts; this.responses = responses;
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getServletPath().equals("/actuator/health")
                || request.getServletPath().startsWith("/actuator/health/");
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        var previous = SecurityContextHolder.getContext().getAuthentication();
        if (previous != null && previous.getPrincipal() instanceof CardioUser principal) {
            CardioUser current;
            try { current = accounts.loadById(principal.getId()); }
            catch (UsernameNotFoundException error) { current = null; }
            if (current == null || !current.isEnabled()) {
                new SecurityContextLogoutHandler().logout(request, response, previous);
                responses.error(response, 401, "AUTHENTICATION_REQUIRED", "Une connexion valide est nécessaire.");
                return;
            }
            current.eraseCredentials();
            var refreshed = UsernamePasswordAuthenticationToken.authenticated(current, null, current.getAuthorities());
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(refreshed);
            // Contexte propre à cette requête, sans hash ; les droits sont relus à chaque accès.
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
