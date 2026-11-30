-- C3-09 : un instantane coherent, sans modification de la base.
-- psql -X -A -t -v ON_ERROR_STOP=1 -v seance_id=1 -f database/export-bidmc-readonly.sql
-- Conserver la sortie complete dans tmp/ (donnees brutes exclues de Git).
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SELECT json_build_object(
  'metadata', (
    SELECT json_build_object(
      'seanceId',s.id, 'sha256',s.csv_sha256,
      'archiveSha256',encode(sha256(s.csv_content),'hex'),
      'source',s.source, 'fileName',s.nom_fichier,
      'rowsRead',s.nb_lignes_lues, 'rowsRejected',s.nb_lignes_rejetees,
      'measurementCount',s.nb_mesures, 'validation',s.bilan_import,
      'creatorActive',u.actif, 'referenceSource',s.reference_source)
    FROM cardioview.seance s JOIN cardioview.utilisateur u ON u.id=s.createur_id
    WHERE s.id=:'seance_id'::bigint),
  'measurements', (
    SELECT coalesce(json_agg(json_build_object(
      'seance_id',m.seance_id, 'index_mesure',m.index_mesure,
      'elapsed_seconds',m.elapsed_seconds::text, 'bpm',m.bpm::text,
      'csv_line_number',m.csv_line_number, 'qualite',m.qualite)
      ORDER BY m.index_mesure),'[]'::json)
    FROM cardioview.mesure m WHERE m.seance_id=:'seance_id'::bigint)
);
ROLLBACK;
