# Tests transverses à venir

Répertoire réservé aux scénarios d'intégration et d'acceptation BF1–BF10.
Ces fonctionnalités ne sont pas réalisées en section 3.1.

Les tests de démarrage actuels résident dans `backend/src/test/`,
`iot-simulator/src/test/` et `analysis-service/tests/`.
Les résultats réellement exécutés sont consignés dans `docs/verification-3.1.md`.

## Audit de données C3-05

`tests/data_audit/` couvre l'outil hors ligne de lecture du CSV : sélection HR
distincte de PULSE, temps, valeurs absentes/non numériques/non finies, doublons,
lacunes, structure CSV et intégrité du fichier. Les jeux de test sont construits
localement dans des dossiers temporaires ; aucun fichier patient n'est nécessaire.

Commande depuis la racine : `python -m unittest discover -s tests/data_audit -v`.
Résultats de cette tâche : `docs/verification-C3-05.md`.

## Validation Java C3-06

Les tests du service CSV et de la commande sont sous
`backend/src/test/java/ma/emsi/cardioview/backend/csv/`. Ils vérifient les rejets
par ligne, les erreurs globales, les compteurs, l'absence de correction silencieuse
et la non-remise de données utilisables pour un fichier bloqué.

`CsvReferenceFileTest` utilise le CSV et le rapport C3-05 réels si la propriété
`cardioview.csv` fournit le chemin du fichier local. Il est ignoré sans ce paramètre.
Les autres tests ne requièrent ni réseau ni PostgreSQL une fois les dépendances installées.

```powershell
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend test "-Dcardioview.csv=$cardioCsvPath"
```

`tests/fixtures/csv/` fournit les exemples construits utilisés pour produire les
bilans de démonstration. Résultats et commandes : `docs/verification-C3-06.md`.

## Import transactionnel C3-07

`CsvImportServiceTest` vérifie la validation préalable, la copie exacte du CSV
et l'absence d'appel à la persistance lorsqu'un fichier est bloqué.
`CsvImportIntegrationTest` vérifie les transactions réellement validées dans
PostgreSQL, les 481 valeurs sources, les contraintes, la précision décimale,
les réimports et quatre appels concurrents. Un trigger créé seulement dans la
base éphémère provoque une erreur après la première insertion pour vérifier
l'annulation de toute la transaction.

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend test '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
docker compose --profile test stop postgres-test
```

Les tests PostgreSQL sont activés uniquement par `cardioview.integration=true`.
Ils refusent le nettoyage si la base n'est pas `cardioview_test_c3_07`.
Résultats exécutés : `docs/verification-C3-07.md` et `docs/imports/c3-07-test-results.json`.

## Interface CSV C3-08

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

`frontend/test/import-workflow.test.js` utilise le runner Node natif. Les tests
couvrent le décodage UTF-8, CSV cité/BOM/CRLF, limites, choix des colonnes,
absence de substitution HR, conservation des décimales, valeurs absentes,
lecture des vrais bilans Java et refus des reçus incohérents/non concordants.
Le dernier test compare le CSV brut BIDMC local à son vrai reçu C3-07 ; il est
ignoré si ce fichier brut, exclu de Git, n'est pas présent. Tous les autres tests
fonctionnent sans réseau ni base. Aucun test frontend n'écrit dans PostgreSQL.

Les contrôles réels dans le navigateur, captures et limites de raccordement
HTTP sont documentés dans `docs/verification-C3-08.md`.

## Authentification et autorisations C3-15

`AuthenticationIntegrationTest` utilise de vrais comptes PostgreSQL et les filtres
Spring Security : connexion correcte/incorrecte, compte inactif/sans rôle, profil
sans hash, fixation de session, CSRF réel, déconnexion et révocation des droits.
Il teste un véritable import pour chaque rôle, un créateur non falsifiable et le
refus d'accès à une séance étrangère. `PasswordEncodingTest` vérifie le sel BCrypt,
les anciens hashes, la limite UTF-8 de 72 octets et la sérialisation sans hash.

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
docker compose --profile test stop postgres-test
```

La base éphémère reste sur 55433, avec garde sur son nom avant nettoyage.
`scripts/Test-Authentication.ps1` teste ensuite le serveur réellement démarré avec
les comptes locaux, sans nouvel import dans la base du projet. Les résultats
conservés dans `docs/security` excluent les secrets de session et mots de passe.

## Authentification React C3-16

`npm --prefix frontend test` exécute désormais deux runners : Node pour les CSV,
bilans et le contrôleur de session (59 tests), puis Vitest/Testing Library avec
jsdom pour les interactions React (15 tests). Aucune écriture en base et aucun
secret de démonstration ne sont utilisés par ces tests automatisés.

Ils couvrent CSRF avant POST, absence de rejeu automatique, cookies inclus,
messages 401/403/réseau, mots de passe non conservés, restauration, déconnexion
non confirmée, anciens résultats asynchrones, rôles, redirections et cache navigateur.
Le vrai navigateur a ensuite été utilisé avec les deux comptes locaux sur le vrai
backend. Résultats, portée exacte de l'essai de session invalidée et captures :
`docs/verification-C3-16.md`. C3-17 n'est pas commencée.
