# PostgreSQL

Le fichier Compose prépare PostgreSQL 18.7 sur `localhost:55432` pour éviter les
services déjà présents sur `5432` et `5433`. Les données persistent dans le volume Docker
`cardioview_postgres_data`. Le compte est réservé au développement local.

Les migrations **canoniques** sont dans
`backend/src/main/resources/db/migration/` : Flyway les exécute au démarrage du
backend ou de la commande d'import. `V1` initialise le schéma et l'historique.
`V2` crée `utilisateur`, `seance`, `mesure`, leurs séquences et contraintes, pour
la seule tâche C3-07 explicitement demandée. Hibernate reste en `validate`.

Chaque séance possède un créateur obligatoire, chaque mesure une séance obligatoire.
Unicités : login, créateur/SHA-256 du CSV, séance/index et séance/temps.
Les valeurs sont en `NUMERIC` sans échelle imposée ; le CSV exact et son bilan
restent conservés dans la séance. Détail : `docs/import-transactionnel.md`.

`verify-import.sql` contient les requêtes de lecture des migrations, tables,
comptages, échantillons et contraintes. Les résultats réellement obtenus sont
sous `docs/imports/`. Le CSV d'export complet y reste local et ignoré par Git.

Le profil Compose `test` ajoute `postgres-test`, PostgreSQL 18.7 sur 55433,
base `cardioview_test_c3_07`, avec données éphémères en mémoire. Les tests
d'intégration vérifient ce nom avant tout nettoyage. Cette base ne remplace pas
la base du projet et n'est pas utilisée par l'application normale.

Ni le simulateur ni le service Python ne possèdent de dépendance de persistance.
Seul le backend métier se connecte à cette base.

Pour arrêter en conservant les données : `docker compose stop postgres`.
Ne pas utiliser `down -v` pour un arrêt courant : cela supprimerait le volume.
