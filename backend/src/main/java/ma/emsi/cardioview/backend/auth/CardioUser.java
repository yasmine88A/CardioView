package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.domain.Utilisateur;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/** Principal sans lien JPA ; le hash est effacé par Spring après la connexion. */
public final class CardioUser extends User {
    private static final long serialVersionUID = 1L;
    private final Long id;
    private final String nom;
    public CardioUser(Utilisateur user) {
        super(user.getLogin(), user.getPasswordHash(), user.isActif() && !user.getRoles().isEmpty(),
                true, true, true, user.getRoles().stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role.getCode())).toList());
        id = user.getId(); nom = user.getNom();
    }
    public Long getId() { return id; }
    public String getNom() { return nom; }
    @JsonIgnore @Override public String getPassword() { return super.getPassword(); }
    public Profile profile() {
        return new Profile(id, nom, getUsername(), getAuthorities().stream()
                .map(authority -> authority.getAuthority().substring(5)).sorted().toList());
    }
    public record Profile(Long id, String nom, String login, List<String> roles) { }
}
