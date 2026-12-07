-- C3-20 : contrôle agrégé en lecture seule, sans export de comptes ou de mots de passe.
SELECT jsonb_build_object(
 'database',current_database(),
 'migrations',(SELECT jsonb_agg(version ORDER BY installed_rank)
     FROM cardioview.flyway_schema_history WHERE version IS NOT NULL),
 'counts',jsonb_build_object(
    'users',(SELECT count(*) FROM cardioview.utilisateur),
    'roles',(SELECT count(*) FROM cardioview.role),
    'associations',(SELECT count(*) FROM cardioview.utilisateur_role),
    'sessions',(SELECT count(*) FROM cardioview.seance),
    'measurements',(SELECT count(*) FROM cardioview.mesure)),
 'fingerprints',jsonb_build_object(
    'utilisateur',(SELECT md5(coalesce(string_agg(to_jsonb(t)::text,E'\n' ORDER BY id),'')) FROM cardioview.utilisateur t),
    'role',(SELECT md5(coalesce(string_agg(to_jsonb(t)::text,E'\n' ORDER BY id),'')) FROM cardioview.role t),
    'utilisateur_role',(SELECT md5(coalesce(string_agg(to_jsonb(t)::text,E'\n' ORDER BY utilisateur_id,role_id),'')) FROM cardioview.utilisateur_role t),
    'seance',(SELECT md5(coalesce(string_agg(to_jsonb(t)::text,E'\n' ORDER BY id),'')) FROM cardioview.seance t),
    'mesure',(SELECT md5(coalesce(string_agg(to_jsonb(t)::text,E'\n' ORDER BY id),'')) FROM cardioview.mesure t))
);
