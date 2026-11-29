-- Lecture seule. À exécuter sur la base de développement CardioView.
SELECT version, description, success
FROM cardioview.flyway_schema_history ORDER BY installed_rank;

SELECT table_name FROM information_schema.tables
WHERE table_schema = 'cardioview' ORDER BY table_name;

SELECT s.id, s.source, s.nom_fichier, u.login AS createur, u.actif,
       s.nb_lignes_lues, s.nb_lignes_rejetees, s.nb_mesures,
       s.csv_sha256, encode(sha256(s.csv_content), 'hex') AS archive_sha256,
       s.reference_source
FROM cardioview.seance s JOIN cardioview.utilisateur u ON u.id = s.createur_id
ORDER BY s.id;

SELECT seance_id, count(*) AS mesures, count(DISTINCT index_mesure) AS index_uniques,
       count(DISTINCT elapsed_seconds) AS temps_uniques,
       min(elapsed_seconds) AS debut_secondes, max(elapsed_seconds) AS fin_secondes,
       min(bpm) AS hr_min, max(bpm) AS hr_max
FROM cardioview.mesure GROUP BY seance_id ORDER BY seance_id;

SELECT m.index_mesure, m.elapsed_seconds, m.bpm, m.csv_line_number, m.qualite
FROM cardioview.mesure m JOIN cardioview.seance s ON s.id = m.seance_id
WHERE s.csv_sha256 = '27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5'
  AND m.index_mesure IN (0, 1, 2, 478, 479, 480)
ORDER BY s.id, m.index_mesure;

SELECT conname, pg_get_constraintdef(oid) AS definition
FROM pg_constraint WHERE connamespace = 'cardioview'::regnamespace
ORDER BY conrelid::regclass::text, conname;
