package ma.emsi.cardioview.backend.importation;

import jakarta.persistence.EntityManager;
import ma.emsi.cardioview.backend.domain.*;
import ma.emsi.cardioview.backend.persistence.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Bean séparé : les appels de CsvImportService traversent réellement le proxy transactionnel. */
@Service
public class ImportTransactionService {
    public static final String LOCAL_LOGIN = "local-import-c3-07";
    private static final String LOCAL_NAME = "Import local C3-07";
    private final UtilisateurRepository users;
    private final SeanceRepository sessions;
    private final MesureRepository measurements;
    private final EntityManager entityManager;

    public ImportTransactionService(UtilisateurRepository users, SeanceRepository sessions,
                                    MesureRepository measurements, EntityManager entityManager) {
        this.users = users;
        this.sessions = sessions;
        this.measurements = measurements;
        this.entityManager = entityManager;
    }

    @Transactional(rollbackFor = Exception.class)
    public CsvImportReceipt persist(ValidatedImport request, Long existingCreatorId) {
        Utilisateur creator;
        if (existingCreatorId == null) {
            // ON CONFLICT gère aussi deux premières commandes locales simultanées.
            String hash = new BCryptPasswordEncoder().encode(UUID.randomUUID() + UUID.randomUUID().toString());
            entityManager.createNativeQuery("""
                    INSERT INTO cardioview.utilisateur(nom,login,password_hash,actif)
                    VALUES (:nom,:login,:hash,false) ON CONFLICT (login) DO NOTHING
                    """).setParameter("nom", LOCAL_NAME).setParameter("login", LOCAL_LOGIN)
                    .setParameter("hash", hash).executeUpdate();
            creator = users.lockByLogin(LOCAL_LOGIN).orElseThrow();
            if (creator.isActif() || !LOCAL_NAME.equals(creator.getNom())) {
                throw new IllegalStateException("L'identité locale réservée ne correspond pas à un compte technique inactif.");
            }
        } else {
            creator = users.lockById(existingCreatorId)
                    .orElseThrow(() -> new IllegalArgumentException("Le créateur demandé n'existe pas."));
        }
        // Le verrou du créateur sérialise les imports concurrents avant cette vérification.
        var existing = sessions.findByCreateurIdAndCsvSha256(creator.getId(), request.sha256());
        if (existing.isPresent()) {
            Seance session = existing.get();
            return new CsvImportReceipt(CsvImportReceipt.Status.ALREADY_IMPORTED, session.getId(), creator.getId(),
                    session.getNomFichier(), session.getCsvSha256(), 0, request.validation().report());
        }
        Seance session = sessions.saveAndFlush(new Seance(creator, request.filename(), request.sourceReference(),
                request.sha256(), request.content(), request.validation().report()));
        measurements.saveAll(request.validation().acceptedRows().stream().map(row -> new Mesure(session, row)).toList());
        measurements.flush(); // Les contraintes SQL sont vérifiées avant de produire le reçu.
        long stored = measurements.countBySeanceId(session.getId());
        if (stored != request.validation().report().rowsAccepted()) {
            throw new IllegalStateException("Le nombre de mesures enregistrées est incohérent.");
        }
        return new CsvImportReceipt(CsvImportReceipt.Status.IMPORTED, session.getId(), creator.getId(),
                session.getNomFichier(), session.getCsvSha256(), stored, request.validation().report());
    }
}
