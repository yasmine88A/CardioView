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
mvn -B -pl backend -am test "-Dcardioview.csv=$cardioCsvPath"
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
mvn -B -pl backend -am test '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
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
mvn -B -pl backend -am verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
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
`docs/verification-C3-16.md`.

## Tests d'authentification et d'autorisations C3-17

`AuthenticationHttpE2eTest` complète les tests C3-15 par 13 cas avec un vrai
Tomcat sur port aléatoire, le client HTTP Java et PostgreSQL éphémère. Les
comptes et CSV sont construits pour les tests, sans utiliser les secrets locaux.
Les 59 contrôles de statut HTTP publiés sont inclus dans ces 13 cas, eux-mêmes
inclus dans les 98 tests backend ; ils ne sont pas comptés une seconde fois.

Une fixture `@TestConfiguration` réduit à cinq secondes le délai des seules
sessions du cas d'expiration. Il attend réellement 6,2 secondes sans requête et
vérifie le 401 du serveur. Il n'appelle pas logout pour simuler une expiration.
Les autres sessions conservent les 1 800 secondes habituelles, vérifiées aussi.
Le nettoyage refuse toute base dont le nom n'est pas `cardioview_test_c3_07`.

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
$cardioEvidence = Join-Path (Get-Location) 'docs/security/c3-17-http-e2e.json'
mvn -B -o -pl backend -am verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath" "-Dcardioview.securityEvidence=$cardioEvidence"
docker compose --profile test stop postgres-test
npm --prefix frontend test
```

Le mode Maven `-o` convient aux dépendances déjà présentes sur ce poste. Lors
d'une première installation, l'omettre pour télécharger les dépendances.
La propriété de preuve est facultative ; sa destination doit être sous
`docs/security` dans le projet. Aucun jeton, cookie ou mot de passe n'y est écrit.

Les suites frontend existantes ont été réexécutées : 59 tests Node et 15 tests
React. Le navigateur a servi à vérifier les deux rôles, la connexion invalide,
les routes protégées et la fermeture entre onglets. Le test d'expiration
naturelle relève du serveur HTTP de test, pas d'une attente de trente minutes
dans le navigateur. Les vraies autorisations d'abonnement WebSocket restent à
tester après implémentation des canaux.

Résultats exécutés, portée des contrôles et captures : `docs/verification-C3-17.md`.


## Verification complementaire C3-09

C3-09 conserve les suites precedentes et ajoute trois cas JUnit : bilan d'import
avec rejets relu par HTTP/SQL et reimport idempotent pour chacun des roles, puis
rollback apres 74 insertions en preservant une seance deja commitee. Le trigger
SQL du rollback existant est reutilise. Une attente React du champ mot de passe
est synchronisee avec `waitFor`, sans changement du composant.

Execution du 30 novembre 2026 : **101 backend + 74 frontend = 175**,
plus **17 tests Python d'audit = 192**, tous reussis. Base de test distincte sur
55434 via le projet Compose `cardioview-c3-09-tests`. La base metier sur 55432
n'est utilisee qu'en lecture seule pour comparer ses 481 mesures a BIDMC 01.
Le nouvel export SQL `database/export-bidmc-readonly.sql` emploie un instantane
READ ONLY et conserve les decimales comme texte. Le comparateur Python C3-07
est reutilise. Les preuves C3-17 et les exports bruts ignores sont conserves.

Commandes, inventaire des tests reutilises, premier echec React corrige,
resultats et limites : `docs/verification-C3-09.md`.


## Import React C3-08B

29 nouveaux tests frontend : 12 Node sur le transport original/multipart, les
bilans 422 et les erreurs ; 17 React sur les deux roles, les etats du formulaire,
le verrou d'envoi, les resultats obsoletes et l'origine des bilans. Ils utilisent
des fichiers et reponses construits, sans ecriture en base.

Execution initiale : **101 backend + 71 Node + 32 React + 17 Python = 221**.
Le build Vite reussit. Les suites backend et leurs gardes de base sont conservees.

`scripts/Test-ReactImport.ps1` execute aussi le connecteur frontend de production
contre le vrai proxy Vite 5174, Spring Boot 8081 et PostgreSQL isole 55434 :
**18 controles reels** pour les deux roles, distincts du total de 221. Les secrets
locaux sont lus en memoire et transmis a Node uniquement par stdin. Le script
refuse une autre URL et exige les identites reservees de la base isolee avant
l'import ; aucun envoi sur l'API metier de 8080/5173.

La SQL relue confirme les index `0,3,5`, les temps `0,3,6`, les HR `94,95,97`,
l'archive CSV et le bilan ; le reimport ne cree rien de plus. Les cinq tables
metier et leurs 481 mesures sont identiques avant/apres la livraison.

Commandes, preparation utilisee et limites : `docs/verification-C3-08B.md`.


### Validation finale C3-08B et correctif FileList

Deux regressions supplementaires portent le frontend a **71 Node + 34 React =
105 tests**, tous reexecutes avec succes avant le commit local. Le formulaire
attend sa restauration de session et le traitement du fichier ; les assertions
asynchrones disposent de 5 s et les cas complets de 15 s. Le SHA-256 WebCrypto
reel et toutes les assertions de securite sont conserves. Le polling reutilise
le bouton observe au lieu de recalculer toute l'accessibilite a chaque passage.

Le controle HTTP utilise le fichier exact `c3-06-mixed.csv` (7/4/3) pour les deux
roles ; les 18 controles reussissent, avec reimports a zero insertion et controles
SQL avant/apres identiques. Aucun nettoyage de la base manuelle n'est lance.
Yasmine confirme le rendu du bilan et du message de reimport dans son navigateur.
Preuves finales : `docs/imports/c3-08b-final-checks.json`.
