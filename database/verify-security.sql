BEGIN READ ONLY;
SELECT version, description, success FROM cardioview.flyway_schema_history
WHERE version IN ('1','2','3') ORDER BY installed_rank;

-- Aucune empreinte de mot de passe complète n'est affichée.
SELECT u.id, u.login, u.actif,
       left(u.password_hash,4) IN ('$2a$','$2b$','$2y$') AS bcrypt,
       coalesce(string_agg(r.code, ', ' ORDER BY r.code), '(aucun)') AS roles
FROM cardioview.utilisateur u
LEFT JOIN cardioview.utilisateur_role ur ON ur.utilisateur_id=u.id
LEFT JOIN cardioview.role r ON r.id=ur.role_id
GROUP BY u.id ORDER BY u.id;

SELECT s.id, s.source, u.login AS createur, s.nom_fichier,
       count(m.id) AS mesures, count(DISTINCT m.index_mesure) AS index_uniques,
       count(DISTINCT m.elapsed_seconds) AS temps_uniques
FROM cardioview.seance s
JOIN cardioview.utilisateur u ON u.id=s.createur_id
LEFT JOIN cardioview.mesure m ON m.seance_id=s.id
GROUP BY s.id,u.login ORDER BY s.id;
ROLLBACK;
