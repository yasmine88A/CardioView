-- Preuves PFA : exécuter chaque SELECT dans pgAdmin et capturer son résultat.
-- Lecture seule : aucun INSERT, UPDATE, DELETE, changement de schéma ou de donnée.
BEGIN TRANSACTION READ ONLY;

-- Capture A : trois tables métier créées par V2.
SELECT table_schema AS "Schéma", table_name AS "Table métier"
FROM information_schema.tables
WHERE table_schema = 'cardioview' AND table_type = 'BASE TABLE'
  AND table_name IN ('utilisateur', 'seance', 'mesure')
ORDER BY table_name;

-- Capture B : migration réellement appliquée.
SELECT version AS "Version", description AS "Migration", success AS "Réussite"
FROM cardioview.flyway_schema_history WHERE version IN ('1', '2')
ORDER BY installed_rank;

-- Capture C : relations réellement présentes dans PostgreSQL (clés étrangères).
SELECT conname AS "Clé étrangère", conrelid::regclass AS "Table enfant",
       confrelid::regclass AS "Table parent", pg_get_constraintdef(oid) AS "Relation"
FROM pg_constraint
WHERE connamespace = 'cardioview'::regnamespace AND contype = 'f'
ORDER BY conname;

-- Capture D : séance importée, sans mot de passe ni contenu binaire du CSV.
SELECT s.id AS "Séance", s.source AS "Source", s.nom_fichier AS "Fichier",
       u.login AS "Créateur", s.nb_lignes_lues AS "Lignes lues",
       s.nb_lignes_rejetees AS "Rejetées", s.nb_mesures AS "Mesures"
FROM cardioview.seance s
JOIN cardioview.utilisateur u ON u.id = s.createur_id
WHERE s.id = 1;

-- Capture E : premières et dernières mesures réelles de la séance 1.
SELECT index_mesure AS "Index source", elapsed_seconds AS "Temps (s)",
       bpm AS "HR (bpm)", csv_line_number AS "Ligne CSV", qualite AS "Qualité technique"
FROM cardioview.mesure
WHERE seance_id = 1 AND index_mesure IN (0, 1, 2, 3, 4, 478, 479, 480)
ORDER BY index_mesure;

-- Capture F : comptages et absence de doublons, sur la séance complète.
SELECT count(*) AS "Mesures", count(DISTINCT index_mesure) AS "Index uniques",
       count(DISTINCT elapsed_seconds) AS "Temps uniques",
       min(elapsed_seconds) AS "Début (s)", max(elapsed_seconds) AS "Fin (s)"
FROM cardioview.mesure WHERE seance_id = 1;

ROLLBACK;
