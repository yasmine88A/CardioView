package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.persistence.UtilisateurRepository;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AccountDetailsService implements UserDetailsService {
    private final UtilisateurRepository users;
    public AccountDetailsService(UtilisateurRepository users) { this.users = users; }
    @Override public CardioUser loadUserByUsername(String login) {
        if (login == null || login.length() > 80) throw unknown();
        return new CardioUser(users.findByLogin(login).orElseThrow(AccountDetailsService::unknown));
    }
    public CardioUser loadById(Long id) {
        return new CardioUser(users.findForAuthenticationById(id).orElseThrow(AccountDetailsService::unknown));
    }
    private static UsernameNotFoundException unknown() { return new UsernameNotFoundException("Connexion refusée."); }
}
