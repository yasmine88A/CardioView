package ma.emsi.cardioview.backend.persistence;

import jakarta.persistence.LockModeType;
import ma.emsi.cardioview.backend.domain.Utilisateur;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface UtilisateurRepository extends JpaRepository<Utilisateur, Long> {
    @EntityGraph(attributePaths = "roles")
    Optional<Utilisateur> findByLogin(String login);
    @EntityGraph(attributePaths = "roles")
    @Query("select u from Utilisateur u where u.id = :id")
    Optional<Utilisateur> findForAuthenticationById(@Param("id") Long id);
    boolean existsByLogin(String login);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Utilisateur u where u.id = :id")
    Optional<Utilisateur> lockById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Utilisateur u where u.login = :login")
    Optional<Utilisateur> lockByLogin(@Param("login") String login);
}
