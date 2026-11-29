package ma.emsi.cardioview.backend.auth;

import ma.emsi.cardioview.backend.importation.*;
import ma.emsi.cardioview.backend.persistence.SeanceRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.InputStream;

@Service
public class AuthorizedImportService {
    private final CsvImportService importer;
    private final SeanceRepository sessions;
    public AuthorizedImportService(CsvImportService importer, SeanceRepository sessions) {
        this.importer = importer; this.sessions = sessions;
    }
    @PreAuthorize("hasAnyRole('RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI')")
    public CsvImportReceipt importCsv(InputStream file, String name, String reference) {
        var user = (CardioUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        // Jamais de createurId fourni par le client.
        return importer.importCsv(file, name, reference, user.getId());
    }
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI') and @seanceAccess.isOwner(#id, authentication)")
    public CsvImportReceipt bilan(Long id) {
        var session = sessions.findById(id).orElseThrow();
        if (!session.estImportee()) throw new IllegalArgumentException("Cette séance ne possède pas de bilan CSV.");
        return new CsvImportReceipt(CsvImportReceipt.Status.IMPORTED, session.getId(), session.getCreateur().getId(),
                session.getNomFichier(), session.getCsvSha256(), session.getNbMesures(), session.getBilanImport());
    }
}
