# CardioView

PFA de Yasmine ANWAR et Fadwa ZARII — EMSI Casablanca Centre, 2026–2027.

**Section 3.1, C3-05 à C3-08 et C3-15 à C3-17 validées par Yasmine.**
**C3-09 validee et conservee localement dans `9a31a30`. C3-08B validee, y compris le correctif FileList et le parcours navigateur.**
Les pages React utilisent la session/CSRF du backend. Le bouton CSV transmet le
fichier original et affiche le bilan serveur. Les fonctions de suivi restent hors
perimetre de cette livraison.

## C3-08B : import React vers l'API protegee

Choisir un CSV possedant `Time [s]` et `HR`, puis cliquer **Verifier et importer**.
Le fichier original est envoye en multipart par `/api/seances/import`, avec le
cookie de session et un jeton CSRF frais. Le panneau affiche import, reimport sans
nouvelle mesure ou rejet 422 ; les bilans JSON historiques restent distincts.
Les deux roles peuvent importer. Aucun rejeu automatique d'une ecriture incertaine.

Pour les essais de cette livraison, utiliser **<http://localhost:5174/connexion>**,
instance separee sur PostgreSQL de test 55434. Utiliser les memes comptes de
demonstration ; leurs secrets restent hors Git. Ne pas effectuer les essais
d'import sur 5173, qui reste relie a la base metier 55432 et aux 481 mesures.

Dernier controle : **105 tests frontend reussis**, **18 controles HTTP reels**
pour les deux roles, build Vite reussi et donnees SQL conservees. La livraison
initiale comptait 221 tests ; ses preuves restent historiques. Commandes, fichiers, limites et parcours :
[verification C3-08B](docs/verification-C3-08B.md).

Les sections C3-08/C3-15/C3-16/C3-17 ci-dessous conservent les preuves historiques
et leurs limites a la date de chacune de ces etapes.

## C3-17 : contrôles de sécurité

Vérification du 29 novembre 2026 : **98 tests backend et 74 tests frontend**
réussis, sans échec ni test ignoré. Treize nouveaux cas utilisent un vrai serveur
HTTP et PostgreSQL éphémère : imports pour les deux rôles, propriétaire imposé
par la session, accès étrangers refusés, cookies, CSRF, déconnexion et expiration
naturelle après inactivité. Le délai de cinq secondes est réservé au test
d'expiration ; l'application conserve ses trente minutes habituelles.

Les comptes locaux ont aussi été testés directement, via le proxy Vite et dans
le navigateur. La séance historique et ses 481 mesures sont conservées.
**Les abonnements WebSocket restent à tester lorsque les canaux seront implémentés.**
Matrice des droits, résultats, commandes et captures réelles :
[vérification C3-17](docs/verification-C3-17.md).

## C3-16 : connexion React

Ouvrir **<http://127.0.0.1:5173/connexion>**. Le formulaire se connecte au backend
existant ; après succès, les deux rôles accèdent à l'importation et leur rôle
est visible. La session est restaurée au rechargement. La déconnexion, les refus,
la perte de session et les pannes réseau ont des états distincts.

Cookie HttpOnly géré par le navigateur, CSRF frais avant chaque POST, aucun
secret dans localStorage/sessionStorage. Les comptes C3-15 restent inchangés.
L'ancien écran de préparation est maintenant protégé sous `/preparation`.

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

Le [compte rendu C3-16](docs/verification-C3-16.md) explique les fichiers, les
74 tests frontend et les contrôles réellement effectués dans le navigateur.
Il contient les liens vers les captures de connexion, erreurs et rôles.

## C3-15 : authentification et autorisations backend

Session serveur avec cookie HttpOnly/SameSite=Lax, CSRF conservé, mots de passe
BCrypt coût 12. V3 ajoute `role` et `utilisateur_role` : un utilisateur peut cumuler
**RESPONSABLE_DONNEES** et **OPERATEUR_SUIVI**. Les deux peuvent importer sous leur
identité. Le bilan d'une séance est privé à son créateur ; les autres routes restent fermées.

API : `GET /auth/csrf`, `POST /auth/login` (formulaire `login`, `password`),
`GET /auth/me`, `POST /auth/logout`, `POST /seances/import` (multipart),
`GET /seances/{id}/bilan-import`. Le proxy Vite conserve le préfixe `/api`.
Obtenir un nouveau jeton CSRF après connexion, déconnexion ou échec de connexion.

Le [contrat d'authentification](docs/authentification.md) explique les échanges,
la matrice des droits, les comptes locaux et les tests. Les comptes de démonstration
sont `demo-responsable` et `demo-operateur` ; leurs secrets sont chiffrés par Windows
dans `tmp/auth-c3-15`, hors Git. La séance historique C3-07 et ses 481 mesures
restent attribuées au compte technique inactif, sans changement de propriétaire.

```powershell
# Vérification HTTP réelle, sans nouvel import dans la base du projet :
.\scripts\Test-Authentication.ps1
```

Résultats et fichiers expliqués : [vérification C3-15](docs/verification-C3-15.md).

## C3-08 : sélectionner un CSV, consulter l'aperçu et un bilan existant

Ouvrir **<http://127.0.0.1:5173/importation>** avec Vite et le backend démarrés.
Le formulaire suit la maquette bordeaux : fichier et colonnes à gauche, bilan à
droite, aperçu en dessous. Le navigateur lit les octets du CSV, conserve les
valeurs textuelles originales et propose `Time [s]` / `HR` si ces colonnes existent.
Il n'assimile jamais PULSE/PR à HR et n'envoie aucun fichier au serveur.

Pour consulter les résultats déjà produits par Java :

1. Choisir `data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv`.
2. Cliquer sur **Lire un bilan JSON du backend**, puis choisir
   `docs/imports/c3-07-bidmc01.json`.
3. Vérifier l'aperçu et le reçu historique : SHA-256 concordant, séance 1,
   481 lignes lues / 481 candidates valides / 0 rejet. Ce n'est pas un nouvel import.

Les bilans sans empreinte sont explicitement signalés comme sans lien vérifiable
avec le CSV sélectionné. Changer le fichier ou les colonnes efface le bilan affiché. Une
association de colonnes différente des noms canoniques permet seulement l'aperçu :
le backend actuel ne possède pas de contrat HTTP de correspondance des colonnes.

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

Le code est expliqué dans [la vérification C3-08](docs/verification-C3-08.md).
Les [instructions pgAdmin](docs/captures-postgresql-pfa.md) et les
[requêtes de captures](database/captures-pfa.sql) permettent de montrer les vraies
tables, relations et 481 mesures de C3-07 sans modifier PostgreSQL.

## C3-07 : enregistrer une séance et ses mesures

Relations : **Utilisateur → plusieurs séances → plusieurs mesures**. Chaque
séance et chaque mesure ont un propriétaire obligatoire par clé étrangère.
La migration Flyway V2 crée `utilisateur`, `seance`, `mesure` et leurs contraintes.
HR et temps sont conservés en `NUMERIC`/`BigDecimal`, avec l'index CSV original,
la ligne source, le CSV exact, son SHA-256 et le bilan JSON de C3-06.

Depuis la racine, avec PostgreSQL CardioView sur le port 55432 :

```powershell
docker compose up -d --wait postgres
.\scripts\Import-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/imports/c3-07-bidmc01.json -SourceReference 'https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv'
```

La commande utilise une identité technique locale **inactive** et n'ouvre aucun
serveur HTTP. Le service normal exige un créateur existant ; l'authentification
reste à implémenter. `IMPORTED` signifie transaction validée ; `ALREADY_IMPORTED`
réutilise la séance du même créateur pour les mêmes octets, sans nouvelles mesures ;
`REJECTED` ne crée aucune séance. Une erreur SQL annule toute la transaction.
Les rejets par ligne restent dans le bilan conservé en base.

Tests sur un PostgreSQL **éphémère distinct**, port 55433 :

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend -am test '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
docker compose --profile test stop postgres-test
```

Documentation : [transaction, relations et choix de stockage](docs/import-transactionnel.md),
[résultats réels C3-07](docs/verification-C3-07.md),
[reçu de l'import](docs/imports/c3-07-bidmc01.json),
[comparaison SQL/source](docs/imports/c3-07-verification.json).
Le fichier [database/verify-import.sql](database/verify-import.sql) fournit les
contrôles SQL en lecture seule. La base du projet conserve réellement la séance
BIDMC 01 et ses 481 mesures après les vérifications.

## C3-06 : valider un CSV et consulter son bilan

Le service Java `CsvValidationService` réutilise le profil étudié en C3-05 :
`Time [s]`, HR distincte de PULSE/PR, valeurs absentes visibles, comparaison précise
des temps et contrôle des doublons. Son bilan donne lignes lues, candidates
acceptées, lignes rejetées avec motifs, erreurs bloquantes et avertissements.
**Aucune ligne n'est enregistrée en base à cette étape.**

Depuis la racine, dans PowerShell :

```powershell
# Validation et bilan JSON, sans démarrer Spring ni utiliser PostgreSQL.
.\scripts\Validate-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/validation/c3-06-bidmc01.json

# Tests Java, avec contrôle du fichier réel et du rapport C3-05 validé.
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend -am test "-Dcardioview.csv=$cardioCsvPath"
```

La commande de validation retourne 0 si le fichier est exploitable, 1 s'il est
bloqué et 2 en cas d'erreur d'exécution. `rowsAccepted` compte des candidates
valides **par ligne**, jamais des insertions. Un fichier globalement bloqué a
`canProceed=false`, même s'il contient de telles candidates ; le service ne remet
alors aucune donnée utilisable au futur import. Une lecture interrompue donne
`allRowsRead=false` et des compteurs limités au préfixe examiné.

Les erreurs de contenu rejettent les lignes concernées ; une structure inexploitable,
un CSV illisible ou un retour temporel en arrière bloque le fichier entier. Les
lacunes restent signalées sans interpolation. Les règles exactes, les limites
techniques et les codes sont dans le [contrat de validation](docs/validation-csv.md).

Livrables : [bilan réel](docs/validation/c3-06-bidmc01.json),
[exemple construit avec rejets](docs/validation/c3-06-mixed.json),
[exemple construit bloqué](docs/validation/c3-06-backwards.json),
[code expliqué et vérifications C3-06](docs/verification-C3-06.md).
Le formulaire React est décrit en C3-08 ci-dessus ; les routes métier restent fermées.

## C3-05 : examiner le premier CSV

Le fichier étudié provient du [BIDMC PPG and Respiration Dataset, v1.0.0](https://physionet.org/content/bidmc/1.0.0/)
de Pimentel, Johnson, Charlton et Clifton, DOI [10.13026/C2208R](https://doi.org/10.13026/C2208R).
La page officielle indique une licence [Open Data Commons Attribution v1.0](https://physionet.org/content/bidmc/view-license/1.0.0/).
Le fichier `LICENSE` d'origine accompagne le téléchargement local. Publication
d'origine : Pimentel et al., DOI [10.1109/TBME.2016.2613124](https://doi.org/10.1109/TBME.2016.2613124).
Référence de la plateforme : Pollard et al., *Nature Health* (2026), DOI
[10.1038/s44360-026-00096-z](https://doi.org/10.1038/s44360-026-00096-z), indiquée sur la page PhysioNet consultée.

Depuis la racine du projet, dans PowerShell :

```powershell
# Télécharge uniquement le CSV 01, sa licence et le manifeste SHA-256.
.\scripts\Get-BidmcSample.ps1

# Lecture du fichier entier et rapports issus des résultats réellement calculés.
python scripts/audit_bidmc_csv.py data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv --checksum-file data/physionet/bidmc/1.0.0/SHA256SUMS.txt --output docs/audits/c3-05-bidmc01.json --markdown docs/audits/c3-05-bidmc01.md

# Tests de l'outil, sans réseau, base ou dépendance Python supplémentaire.
python -m unittest discover -s tests/data_audit -v
```

`Get-BidmcSample.ps1` contrôle l'empreinte officielle et conserve un CSV déjà
présent sans le remplacer. Le dataset brut se trouve dans `data/` et reste ignoré
par Git. `audit_bidmc_csv.py` lit les octets, conserve leur empreinte, sélectionne
`Time [s]` et **HR**, puis examine toutes les lignes. `PULSE` reste distinct de HR.
L'outil détecte les anomalies sans modifier le fichier ni écrire dans PostgreSQL.
Une cadence attendue de 1 seconde est utilisée pour ce fichier Numerics, conformément
à la description PhysioNet ; aucun seuil clinique n'est ajouté.

Les valeurs absentes et les trous temporels sont comptés séparément. Des mesures
successives avec le même bpm ne sont pas des doublons : le contrôle des doublons
porte ici sur l'instant. L'audit ne remplace pas la validation métier du futur import.

Livrables : [résultats générés](docs/audits/c3-05-bidmc01.md),
[résultats JSON](docs/audits/c3-05-bidmc01.json),
[code expliqué et vérifications C3-05](docs/verification-C3-05.md).
L'authentification et le modèle UML/JPA ont ensuite été réalisés en C3-07/C3-15 ;
la validation Java locale est décrite en C3-06 ci-dessus.

## Composants et justification

| Composant | Technologies | Responsabilité |
| --- | --- | --- |
| Interface | React, JavaScript, Recharts, React Router, Vite | Interface bordeaux, routage, futur suivi |
| Backend | Java 21, Spring Boot 3.5.16, Security, JPA | API et futur métier ; seul écrivain PostgreSQL |
| Persistance | PostgreSQL 18.7, Flyway | Schéma versionné, validation Hibernate |
| Simulateur | Application Spring Boot séparée, WebSocket | Structure prête ; génération à réaliser |
| Analyse | Python, FastAPI, Uvicorn | Structure prête ; calculs ARIMA/XGBoost à réaliser |
| Outillage | Git, GitHub, Maven, npm, pytest, Postman, Compose | Versionnement et contrôles reproductibles |

React utilise REST pour les commandes et, ultérieurement, `/ws/suivi` pour le
suivi. Le simulateur utilisera `/ws/iot` vers le backend. FastAPI recevra des
fenêtres passées via REST depuis le backend. IoT et Python n'écrivent pas en base.
`IMPORTED` relira des données conservées ; `SIMULATED` créera des données artificielles.

## Arborescence créée

```text
CardioView/
├── frontend/
│   ├── src/
│   │   ├── pages/               # Préparation et Importation
│   │   ├── components/ImportReportPanel.jsx
│   │   ├── lib/                 # API, aperçu CSV, lecture des bilans Java
│   │   ├── styles/              # Thème bordeaux et importation
│   │   ├── App.jsx
│   │   └── main.jsx
│   ├── index.html
│   ├── vite.config.js
│   ├── package.json
│   ├── package-lock.json
│   └── test/import-workflow.test.js
├── backend/
│   ├── src/main/java/ma/emsi/cardioview/backend/
│   │   ├── CardioViewApplication.java
│   │   ├── config/SecurityConfig.java
│   │   ├── domain/              # Utilisateur, Role, Seance, Mesure, SourceType
│   │   ├── auth/                # connexion, permissions, profil et comptes locaux
│   │   ├── persistence/         # repositories JPA
│   │   ├── importation/         # validation puis transaction
│   │   └── csv/                 # service, bilan, DTO temporaires et commande locale
│   ├── src/main/java/ma/emsi/cardioview/tools/  # CsvImportCli et AccountCli
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   ├── application-dev.yml
│   │   └── db/migration/        # V1 initialisation, V2 import, V3 roles
│   ├── src/test/
│   └── pom.xml
├── iot-simulator/
│   ├── src/main/java/ma/emsi/cardioview/iot/
│   ├── src/main/resources/application.yml
│   ├── src/test/
│   └── pom.xml
├── analysis-service/
│   ├── app/main.py
│   ├── training/README.md
│   ├── tests/test_bootstrap.py
│   ├── requirements.txt
│   ├── requirements-dev.txt
│   ├── requirements-dev.lock
│   └── pytest.ini
├── database/                   # notice et contrôles SQL
├── docs/
│   ├── decisions.md
│   ├── verification-3.1.md
│   ├── verification-C3-05.md
│   ├── verification-C3-06.md
│   ├── verification-C3-07.md
│   ├── verification-C3-08.md
│   ├── captures-postgresql-pfa.md
│   ├── import-transactionnel.md
│   ├── imports/                 # reçus et preuves SQL de C3-07
│   ├── validation-csv.md
│   ├── validation/              # bilans JSON exécutés en C3-06
│   └── audits/c3-05-bidmc01.{json,md}
├── scripts/
│   ├── Get-BidmcSample.ps1
│   ├── audit_bidmc_csv.py
│   ├── Validate-Csv.ps1
│   ├── Import-Csv.ps1
│   ├── verify_stored_bidmc.py
│   ├── Initialize-Dev.ps1
│   ├── Use-Java21.ps1
│   └── Test-Smoke.ps1
├── tests/
│   ├── data_audit/test_audit_bidmc_csv.py
│   ├── fixtures/csv/            # cas construits, sans données patient
│   └── README.md
├── pom.xml
├── docker-compose.yml
├── .env.example
├── .gitignore
├── .gitattributes
├── .editorconfig
└── README.md
```

Pour les étapes futures, prévoir dans le backend les modules `auth`, `importation`,
`seances`, `executions`, `mesures`, `analyses` et `websocket`, chacun avec ses
contrôleurs, DTO, services et repositories nécessaires. Le frontend recevra les
six pages Connexion, Importation, Séances, Simulation, Suivi et Historique, avec
des composants communs. Le simulateur recevra génération, pilotage et client WS.
Le service Python recevra modèles, préparation, entraînement et évaluation.
Le module `importation` existe désormais pour C3-07 ; les autres extensions restent
proposées et ne sont pas créées avec du code vide.

## Préparer Windows

Le dossier est déjà ouvert dans Codex :
`C:\Users\user\Documents\ChatGPT\CardioView`. Aucune sélection manuelle n'est requise.
Commandes PowerShell depuis ce dossier :

```powershell
Set-Location 'C:\Users\user\Documents\ChatGPT\CardioView'
. .\scripts\Use-Java21.ps1
.\scripts\Initialize-Dev.ps1
docker compose up -d --wait postgres
```

`Use-Java21.ps1` corrige le chemin Java **pour le terminal courant uniquement**.
L'alias Oracle présent dans le PATH ne répondait pas au contrôle initial ; le
JDK explicite fonctionne. `Initialize-Dev.ps1` crée `.env` avec un mot de passe
aléatoire sans l'afficher et conserve un fichier déjà présent.

Docker Desktop doit fonctionner en mode conteneurs Linux. Compose lance seulement
PostgreSQL, sur `127.0.0.1:55432` ; les services sur 5432 et 5433 restent indépendants.
Spring lit `.env` depuis la racine ou le répertoire de son module.
Ne jamais placer de secret dans `VITE_*` : ces variables sont publiques côté navigateur.

## Installer puis démarrer

Les dépendances installées ne sont pas versionnées ; les manifestes et verrous le sont.

```powershell
npm --prefix frontend ci
python -m venv analysis-service/.venv
analysis-service/.venv/Scripts/python.exe -m pip install -r analysis-service/requirements-dev.lock
```

Ouvrir quatre terminaux depuis la racine (les commandes suivantes restent au premier plan) :

```powershell
# Terminal 1 : backend, PostgreSQL doit être prêt
. .\scripts\Use-Java21.ps1
mvn -pl backend -am package -DskipTests
java -jar backend/target/backend-0.1.0-SNAPSHOT.jar

# Terminal 2 : service IoT, aucune génération en section 3.1
. .\scripts\Use-Java21.ps1
mvn -pl iot-simulator -am package -DskipTests
java -jar iot-simulator/target/iot-simulator-0.1.0-SNAPSHOT.jar

# Terminal 3 : service Python d'analyse expérimentale
analysis-service/.venv/Scripts/python.exe -m uvicorn app.main:app --app-dir analysis-service --host 127.0.0.1 --port 8000

# Terminal 4 : interface
npm --prefix frontend run dev
```

| URL locale | Usage |
| --- | --- |
| <http://127.0.0.1:5173> | Interface et contrôle réel du point de santé backend |
| <http://127.0.0.1:8080/actuator/health> | Santé backend, avec PostgreSQL en profil dev |
| <http://127.0.0.1:8081/actuator/health> | Santé du service IoT indépendant |
| <http://127.0.0.1:8000/health> | Santé FastAPI et disponibilité par modèle ([C4-15](analysis-service/README.md)) |
| <http://127.0.0.1:8000/docs> | Documentation technique FastAPI |

Le proxy Vite transmet `/api/*` vers Spring Boot en retirant `/api`. Il évite une
configuration CORS générale. Le client `api.js` centralise les requêtes, les erreurs,
les cookies et un délai maximal de 5 secondes. Le backend expose la santé et les
routes documentées en C3-15 ; les autres routes renvoient un refus. L'import et
le bilan sont protégés par rôle et propriétaire. Les WebSocket sont des
dépendances/préparations, pas des échanges métier déjà fonctionnels.

## Vérifier

```powershell
. .\scripts\Use-Java21.ps1
mvn -B verify
npm --prefix frontend run build
npm --prefix frontend test
Push-Location analysis-service
.\.venv\Scripts\python.exe -m pytest -q
Pop-Location
docker compose config --quiet
# Nécessite les quatre services démarrés :
.\scripts\Test-Smoke.ps1
```

Les tests Java de démarrage utilisent le profil `test`, sans datasource, pour vérifier le
démarrage HTTP et les règles de fermeture. Ils ne constituent pas un test de base.
Ils couvrent aussi le service CSV et sa commande locale. Le contrôle optionnel
du CSV réel est activé par `-Dcardioview.csv=<chemin absolu>` ; sans ce paramètre,
ce seul test est ignoré pour permettre un clone sans données brutes.
Le démarrage réel avec PostgreSQL, la migration et les requêtes HTTP sont vérifiés
séparément. Résultats observés et limites : [vérification 3.1](docs/verification-3.1.md).

Sous Windows, arrêter un backend lancé directement depuis le JAR de `target/`
avant `mvn verify` ou `mvn package` : ce processus peut verrouiller le JAR lors
du reconditionnement. `mvn test` et la commande de validation ne remplacent pas ce JAR.

Arrêt des processus au premier plan : `Ctrl+C` dans chaque terminal.
Arrêt PostgreSQL en conservant les données : `docker compose stop postgres`.

## Git : commandes employées et sens

Le dossier contenait déjà `.git` sans commit et sans distant. Il a été réutilisé
comme clone de travail du dépôt vide, sans créer un second dépôt GitHub.

```powershell
git status --short --branch          # État local avant toute modification
git ls-remote https://github.com/yasmine88A/CardioView.git # Vérification distante vide
git remote add origin https://github.com/yasmine88A/CardioView.git
git fetch origin                    # Lecture des références distantes, sans push
git branch -m main                  # Renomme la branche initiale master
git commit --allow-empty -m 'chore: creer le point de depart local CardioView'
git switch -c codex/initialisation-3-1 # Isole le travail de la section 3.1
git remote -v                       # Contrôle de l'URL fetch/push
```

Le commit vide donne un point d'ancrage à `main`, sans y placer du code non vérifié.
La section 3.1 validée a ensuite été enregistrée localement dans le commit
`99f4d87`, puis `git switch -c codex/c3-05-audit-bidmc` a isolé la tâche C3-05.
Après validation de C3-05, le commit local `c6405f5` l'a enregistrée, puis
`git switch -c codex/c3-06-validation-csv` a isolé C3-06. Après sa validation,
le commit local `abaaef4` l'a enregistrée et la branche `codex/c3-07-import-transactionnel`
a été créée. Après validation de C3-07, le commit local `0079d12` l'a enregistrée,
puis `codex/c3-08-interface-import` a isolé l'interface. Après validation de C3-08,
le commit local `631c13a` l'a enregistrée. `codex/c3-15-authentification` a isolé
C3-15, ensuite validée et conservée dans le commit local `fdb88c6`.
La branche `codex/c3-16-authentification-react` isole C3-16, en attente de validation.
Aucun push ni fusion dans `main` n'a été effectué. `.gitignore` exclut notamment
`.env`, les dépendances, sorties, données et modèles.

## Points à valider avant la suite

Voir [décisions et ambiguïtés](docs/decisions.md), notamment l'association UML de la
configuration de simulation. Le raccordement CSV C3-08B est valide. Les autres API métier,
les échanges WS et les modèles attendent les prochaines tâches autorisées.
Le rapport LaTeX n'est pas modifié.
