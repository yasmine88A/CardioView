package ma.emsi.cardioview.backend.seance;

import ma.emsi.cardioview.backend.auth.CardioUser;
import ma.emsi.cardioview.backend.domain.SourceType;
import ma.emsi.cardioview.backend.persistence.SeanceRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class SeanceListService {
    private final SeanceRepository sessions;

    public SeanceListService(SeanceRepository sessions) {
        this.sessions = sessions;
    }

    @PreAuthorize("hasRole('OPERATEUR_SUIVI')")
    @Transactional(readOnly = true)
    public Result list(SourceType source, int page, int size) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication.getPrincipal() instanceof CardioUser operator) || !operator.isEnabled()) {
            throw new AccessDeniedException("Accès à la liste refusé.");
        }
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Pagination invalide.");
        }
        var rows = sessions.listOwned(operator.getId(), source == null ? null : source.name(),
                size + 1, (long) page * size);
        var content = rows.stream().limit(size).map(row -> new Item(row.getId(),
                SourceType.valueOf(row.getSource()), row.getDateCreation().toInstant(ZoneOffset.UTC),
                row.getNomFichier(), row.getNbMesures(), row.getDureeSecondes())).toList();
        return new Result(content, page, size, rows.size() > size);
    }

    public record Result(List<Item> content, int page, int size, boolean hasNext) { }

    public record Item(Long id, SourceType source, Instant dateCreation, String nomFichier,
                       Long nbMesures, BigDecimal dureeSecondes) { }
}
