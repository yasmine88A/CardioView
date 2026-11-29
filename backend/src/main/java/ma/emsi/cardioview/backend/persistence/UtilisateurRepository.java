package ma.emsi.cardioview.backend.persistence;

import jakarta.persistence.LockModeType;
import ma.emsi.cardioview.backend.domain.Utilisateur;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;

public interface UtilisateurRepository extends JpaRepository<Utilisateur, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Utilisateur u where u.id = :id")
    Optional<Utilisateur> lockById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Utilisateur u where u.login = :login")
    Optional<Utilisateur> lockByLogin(@Param("login") String login);
}
