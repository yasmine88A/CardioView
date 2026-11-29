# PostgreSQL

Le fichier Compose prépare PostgreSQL 18.7 sur `localhost:55432` pour éviter les
services déjà présents sur `5432` et `5433`. Les données persistent dans le volume Docker
`cardioview_postgres_data`. Le compte est réservé au développement local.

Les migrations **canoniques** sont dans
`backend/src/main/resources/db/migration/` : Flyway les exécute au démarrage du
backend. `V1` initialise seulement le schéma `cardioview` (et l'historique Flyway).
Les tables métier attendent l'examen UML et la validation des sections 3.4/3.5.
Hibernate est configuré en `validate`, sans création automatique des tables.

Ni le simulateur ni le service Python ne possèdent de dépendance de persistance.
Seul le backend métier se connecte à cette base.

Pour arrêter en conservant les données : `docker compose stop postgres`.
Ne pas utiliser `down -v` pour un arrêt courant : cela supprimerait le volume.
