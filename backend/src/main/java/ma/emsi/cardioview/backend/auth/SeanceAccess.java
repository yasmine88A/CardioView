package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.persistence.SeanceRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service("seanceAccess")
public class SeanceAccess {
    private final SeanceRepository sessions;
    public SeanceAccess(SeanceRepository sessions) { this.sessions = sessions; }
    @Transactional(readOnly = true)
    public boolean isOwner(Long id, Authentication authentication) {
        return id != null && authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CardioUser user
                && sessions.existsByIdAndCreateurId(id, user.getId());
    }
    /** Garde des futurs services ; aucun suivi n'est développé ici. */
    @PreAuthorize("hasRole('OPERATEUR_SUIVI') and @seanceAccess.isOwner(#id, authentication)")
    public void requireSuiviAccess(Long id) { }
}
