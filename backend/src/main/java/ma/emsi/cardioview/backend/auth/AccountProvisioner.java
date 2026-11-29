package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.persistence.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

/** Création locale explicite ; aucune inscription publique ni API d'administration. */
@Service
public class AccountProvisioner {
    private final UtilisateurRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder encoder;
    public AccountProvisioner(UtilisateurRepository users, RoleRepository roles, PasswordEncoder encoder) {
        this.users = users; this.roles = roles; this.encoder = encoder;
    }
    @Transactional
    public CardioUser.Profile create(String login, String nom, CharSequence password, Set<String> codes) {
        if (login == null || !login.matches("[A-Za-z0-9][A-Za-z0-9._-]{2,79}")
                || login.equals(ma.emsi.cardioview.backend.importation.ImportTransactionService.LOCAL_LOGIN)
                || nom == null || nom.isBlank() || nom.length() > 120 || nom.chars().anyMatch(Character::isISOControl)
                || codes == null || codes.isEmpty() || !Role.CODES.containsAll(codes))
            throw new IllegalArgumentException("Identité ou rôles invalides.");
        if (password == null || password.length() < 12 || password.toString().isBlank()
                || password.toString().getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("Le mot de passe doit contenir au moins 12 caractères et au plus 72 octets UTF-8.");
        if (users.existsByLogin(login)) throw new IllegalArgumentException("Cet identifiant existe déjà ; aucun compte n'a été modifié.");
        var assigned = codes.stream().map(code -> roles.findByCode(code).orElseThrow())
                .collect(Collectors.toSet());
        var user = users.saveAndFlush(new Utilisateur(nom.strip(), login, encoder.encode(password), true, assigned));
        return new CardioUser(user).profile();
    }
}
