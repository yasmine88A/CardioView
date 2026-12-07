-- C3-20 : SELECT uniquement. À exécuter dans une transaction READ ONLY.
-- Ne sélectionne ni comptes, ni mots de passe, ni contenu brut des fichiers.
WITH measurement_counts AS (
    SELECT seance_id, count(*) AS n FROM cardioview.mesure GROUP BY seance_id
),
duplicate_indexes AS (
    SELECT count(*) AS n FROM cardioview.mesure GROUP BY seance_id, index_mesure HAVING count(*) > 1
),
duplicate_times AS (
    SELECT count(*) AS n FROM cardioview.mesure GROUP BY seance_id, elapsed_seconds HAVING count(*) > 1
),
duplicate_imports AS (
    SELECT count(*) AS n FROM cardioview.seance WHERE csv_sha256 IS NOT NULL
    GROUP BY createur_id, csv_sha256 HAVING count(*) > 1
)
SELECT jsonb_build_object(
    'database', current_database(),
    'migrations', (SELECT jsonb_agg(jsonb_build_object('version', version, 'success', success)
        ORDER BY installed_rank) FROM cardioview.flyway_schema_history WHERE version IS NOT NULL),
    'counts', jsonb_build_object(
        'sessions', (SELECT count(*) FROM cardioview.seance),
        'measurements', (SELECT count(*) FROM cardioview.mesure),
        'configurations', (SELECT count(*) FROM cardioview.configuration_simulation),
        'executions', (SELECT count(*) FROM cardioview.execution)),
    'imports', coalesce((SELECT jsonb_agg(jsonb_build_object(
        'seanceId', s.id, 'source', s.source, 'filename', s.nom_fichier,
        'sha256', s.csv_sha256,
        'archiveSha256Matches', s.csv_sha256 = encode(sha256(s.csv_content), 'hex'),
        'rowsRead', s.nb_lignes_lues, 'rowsAccepted', s.nb_mesures, 'rowsRejected', s.nb_lignes_rejetees,
        'storedMeasurements', coalesce(m.n, 0),
        'reportRowsRead', s.bilan_import->'rowsRead',
        'reportRowsAccepted', s.bilan_import->'rowsAccepted',
        'reportRowsRejected', s.bilan_import->'rowsRejected',
        'reportRejectionDetails', jsonb_array_length(s.bilan_import->'rejectedRows'),
        'canProceed', s.bilan_import->'canProceed',
        'rejectionCodes', (SELECT jsonb_agg(reason->>'code' ORDER BY rejected->>'line', reason->>'code')
            FROM jsonb_array_elements(s.bilan_import->'rejectedRows') rejected
            CROSS JOIN LATERAL jsonb_array_elements(rejected->'reasons') reason),
        'executions', (SELECT count(*) FROM cardioview.execution e WHERE e.seance_id=s.id))
        ORDER BY s.id) FROM cardioview.seance s LEFT JOIN measurement_counts m ON m.seance_id=s.id
        WHERE s.source='IMPORTED'), '[]'::jsonb),
    'configurations', coalesce((SELECT jsonb_agg(jsonb_build_object(
        'id', c.id, 'executionId', e.id, 'seanceId', e.seance_id, 'source', s.source,
        'durationSeconds', c.duree_secondes, 'intervalSeconds', c.intervalle_secondes,
        'scenario', c.scenario, 'initialBpm', c.bpm_initial, 'seed', c.graine,
        'state', e.etat, 'position', e.position_courante)
        ORDER BY c.id)
        FROM cardioview.configuration_simulation c
        JOIN cardioview.execution e ON e.configuration_simulation_id=c.id
        JOIN cardioview.seance s ON s.id=e.seance_id), '[]'::jsonb),
    'executions', coalesce((SELECT jsonb_agg(jsonb_build_object(
        'id', e.id, 'seanceId', e.seance_id, 'operatorId', e.operateur_id, 'mode', e.mode,
        'state', e.etat, 'position', e.position_courante,
        'start', e.date_debut, 'end', e.date_fin)
        ORDER BY e.id) FROM cardioview.execution e), '[]'::jsonb),
    'measurementSample', coalesce((SELECT jsonb_agg(to_jsonb(sample) ORDER BY sample.seance_id, sample.index_mesure)
        FROM (SELECT seance_id, index_mesure, elapsed_seconds, bpm, csv_line_number, qualite
              FROM cardioview.mesure ORDER BY seance_id, index_mesure LIMIT 8) sample), '[]'::jsonb),
    'integrity', jsonb_build_object(
        'orphanSessions', (SELECT count(*) FROM cardioview.seance s LEFT JOIN cardioview.utilisateur u
            ON u.id=s.createur_id WHERE u.id IS NULL),
        'orphanMeasurements', (SELECT count(*) FROM cardioview.mesure m LEFT JOIN cardioview.seance s
            ON s.id=m.seance_id WHERE s.id IS NULL),
        'orphanExecutionSessions', (SELECT count(*) FROM cardioview.execution e LEFT JOIN cardioview.seance s
            ON s.id=e.seance_id WHERE s.id IS NULL),
        'orphanExecutionOperators', (SELECT count(*) FROM cardioview.execution e LEFT JOIN cardioview.utilisateur u
            ON u.id=e.operateur_id WHERE u.id IS NULL),
        'orphanConfigurations', (SELECT count(*) FROM cardioview.configuration_simulation c LEFT JOIN cardioview.execution e
            ON e.configuration_simulation_id=c.id WHERE e.id IS NULL),
        'orphanResults', (SELECT count(*) FROM cardioview.resultat_modele r LEFT JOIN cardioview.execution e
            ON e.id=r.execution_id WHERE e.id IS NULL),
        'orphanUserRoles', (SELECT count(*) FROM cardioview.utilisateur_role ur
            LEFT JOIN cardioview.utilisateur u ON u.id=ur.utilisateur_id
            LEFT JOIN cardioview.role r ON r.id=ur.role_id WHERE u.id IS NULL OR r.id IS NULL),
        'duplicatedMeasureIndexes', (SELECT count(*) FROM duplicate_indexes),
        'duplicatedMeasureTimes', (SELECT count(*) FROM duplicate_times),
        'duplicatedImports', (SELECT count(*) FROM duplicate_imports),
        'sharedConfigurations', (SELECT count(*) FROM (SELECT configuration_simulation_id
            FROM cardioview.execution WHERE configuration_simulation_id IS NOT NULL
            GROUP BY configuration_simulation_id HAVING count(*) > 1) duplicates),
        'mismatchedSources', (SELECT count(*) FROM cardioview.execution e JOIN cardioview.seance s
            ON s.id=e.seance_id WHERE e.mode<>s.source),
        'invalidConfigurationMode', (SELECT count(*) FROM cardioview.execution
            WHERE (mode='IMPORTED' AND configuration_simulation_id IS NOT NULL)
               OR (mode='SIMULATED' AND configuration_simulation_id IS NULL)),
        'importCountersMismatch', (SELECT count(*) FROM cardioview.seance s
            LEFT JOIN measurement_counts m ON m.seance_id=s.id
            WHERE source='IMPORTED' AND (
                nb_lignes_lues <> nb_lignes_rejetees+nb_mesures
                OR nb_mesures IS DISTINCT FROM coalesce(m.n,0)
                OR (bilan_import->>'rowsRead')::bigint IS DISTINCT FROM nb_lignes_lues
                OR (bilan_import->>'rowsAccepted')::bigint IS DISTINCT FROM nb_mesures
                OR (bilan_import->>'rowsRejected')::bigint IS DISTINCT FROM nb_lignes_rejetees
                OR jsonb_array_length(bilan_import->'rejectedRows') IS DISTINCT FROM nb_lignes_rejetees)),
        'simulatedMeasurements', (SELECT count(*) FROM cardioview.mesure m
            JOIN cardioview.seance s ON s.id=m.seance_id WHERE s.source='SIMULATED'),
        'invalidSnapshots', (SELECT count(*) FROM cardioview.execution WHERE position_courante<0
            OR (etat='PREPARED' AND (position_courante<>0 OR date_debut IS NOT NULL OR date_fin IS NOT NULL))
            OR (etat IN ('RUNNING','PAUSED') AND (date_debut IS NULL OR date_fin IS NOT NULL))
            OR (etat IN ('STOPPED','FINISHED') AND (date_debut IS NULL OR date_fin IS NULL OR date_fin<date_debut)))),
    'validatedConstraints', (SELECT jsonb_agg(jsonb_build_object(
        'table', c.conrelid::regclass::text, 'name', c.conname, 'type', c.contype, 'validated', c.convalidated)
        ORDER BY c.conrelid::regclass::text, c.conname)
        FROM pg_constraint c WHERE c.connamespace='cardioview'::regnamespace AND c.contype IN ('f','u','p','c'))
);
