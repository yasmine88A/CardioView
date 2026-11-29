# C3-08 — Interface React d'import CSV

## État livré

Vérification réalisée le **29 novembre 2026**, après validation explicite de
C3-07. L'interface est disponible à
<http://127.0.0.1:5173/importation>. PostgreSQL, Spring Boot et Vite restent
démarrés pour la vérification visuelle de Yasmine.

Le travail reste limité à C3-08 et aux preuves PostgreSQL demandées. Aucun
fichier LaTeX n'est modifié, aucun push GitHub n'est effectué et C3-09 n'est pas
commencée. C3-07 validée a été enregistrée dans le commit local `0079d12`, puis
la branche `codex/c3-08-interface-import` a isolé cette livraison.

**Limite fonctionnelle : l'envoi du CSV depuis React n'est pas disponible.**
Les services Java de validation et de persistance existent, mais aucune API HTTP
de validation/import ni authentification n'est implémentée. Spring Security
n'autorise que la santé. Le bouton « Vérifier et importer » reste désactivé et
l'écran indique cette limite avant toute sélection. Aucun résultat serveur n'est
simulé et aucun nouveau CSV n'est importé pendant ces essais React.

## Code créé et modifié

| Fichier | Responsabilité et fonctionnement |
| --- | --- |
| `frontend/src/pages/ImportPage.jsx` | Formulaire de sélection/glisser-déposer, choix temps/HR, aperçu de cinq lignes, lecture d'un bilan JSON ; état de santé réel via le client API existant. Un changement de CSV ou de colonnes efface le bilan. Des identifiants de lecture empêchent un résultat asynchrone ancien de remplacer la sélection courante. |
| `frontend/src/lib/csvPreview.js` | Décodage UTF-8 strict, lecture CSV cité via Papa Parse, contrôles de structure et limites, valeurs originales conservées comme chaînes. Empreinte SHA-256 calculée sur les octets exacts, avant toute normalisation des noms de colonnes. |
| `frontend/src/lib/backendReport.js` | Lecture des formats réels C3-06 et C3-07 ; vérification des types, compteurs, motifs et statuts. Pour les reçus avec empreinte : SHA-256, nombre de lignes et colonnes doivent correspondre au CSV choisi. Un bilan sans empreinte porte un avertissement explicite. |
| `frontend/src/components/ImportReportPanel.jsx` | Présentation des lignes lues/candidates valides/rejetées, erreurs bloquantes, motifs par ligne avec pagination, avertissements et référence de séance quand le reçu concorde. Les candidates ne sont jamais présentées comme des insertions en cas de blocage. |
| `frontend/src/styles/import.css` | Thème bordeaux/rose, zone CSV, sélecteurs, cartes de bilan et tableau. Deux panneaux en bureau, empilement sur écran étroit, focus clavier visibles. |
| `frontend/src/App.jsx`, `src/main.jsx`, `index.html` | Route `/importation`, navigation active, chargement du style et titre de navigateur commun. La page de préparation reste accessible à `/`. |
| `frontend/package.json`, `package-lock.json` | Papa Parse **5.7.1** verrouillé et commande `npm test` utilisant le runner Node natif ; aucune dépendance de test supplémentaire. |
| `frontend/test/import-workflow.test.js` | 38 cas automatisés, dont lecture du vrai CSV BIDMC local et des vrais bilans enregistrés dans le dépôt. |
| `database/captures-pfa.sql` | Six requêtes de preuves PostgreSQL ; transaction READ ONLY terminée par ROLLBACK. |
| `docs/captures-postgresql-pfa.md`, `preuves-postgresql-c3-08.txt` | Instructions pgAdmin, légendes possibles et sortie réelle des requêtes préparées. |
| `README.md`, `tests/README.md`, `docs/decisions.md` | Commandes, explication du parcours et limites de raccordement. |

Le backend, son modèle JPA et ses migrations restent ceux validés en C3-07.
La maquette d'importation du rapport a servi de référence : sélection et colonnes
à gauche, bilan à droite, aperçu en dessous. Le champ « nom de séance » n'a pas
de propriété dans le modèle détaillé existant ; il n'est pas présenté comme un
champ enregistré. Les liens vers les futures pages métier attendent leurs tâches.

## Lecture locale et bilans existants

- CSV UTF-8 avec séparateur virgule, au plus **10 Mio**, **100 000 lignes** et
  **256 colonnes**. Ces limites techniques ne sont pas des seuils cliniques.
- Le BOM, les champs cités, CRLF et champs contenant une virgule sont gérés.
  Les lignes réellement vides et les nombres de champs incorrects restent visibles.
- `Time [s]` et `HR` sont présélectionnées seulement si elles existent. PULSE/PR
  ne remplacent jamais HR. Une autre association permet l'aperçu mais ne modifie
  ni le fichier ni le contrat du validateur Java, qui attend les noms canoniques.
- Les cellules absentes ou non numériques sont mises en évidence. Les doublons,
  incohérences temporelles et décisions d'import restent ceux du **bilan Java**,
  et ne sont pas recalculés comme un résultat métier dans le navigateur.
- Aucun bilan n'est chargé automatiquement. Le fichier JSON est choisi par
  l'utilisateur ; l'écran le désigne comme **rapport existant**, sans nouvel envoi.
- Une concordance SHA-256 relie le reçu au fichier ; elle ne constitue pas une
  signature d'authenticité du rapport. Sans empreinte, la liaison n'est pas vérifiable.

Pour obtenir un nouveau bilan local sans écrire dans PostgreSQL, réutiliser la
commande Java C3-06, depuis la racine :

```powershell
.\scripts\Validate-Csv.ps1 -CsvPath 'chemin/vers/fichier.csv' -OutputPath 'tmp/bilan-validation.json'
```

Puis sélectionner ce CSV et lire `tmp/bilan-validation.json` dans l'écran. Un
bilan C3-06 n'ayant pas de SHA-256 est clairement signalé comme non lié de façon
vérifiable au CSV. La commande transactionnelle C3-07 n'est pas nécessaire pour
ces captures et n'a pas été relancée.

## Tests réellement exécutés

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

Résultat final : **38 tests réussis, 0 échec, 0 ignoré**. Sortie conservée dans
[`c3-08-frontend-tests.txt`](c3-08-frontend-tests.txt). La compilation Vite réussit :
31 modules transformés, bundle JavaScript d'environ 298 Ko (95 Ko gzip).

Les tests couvrent notamment :

- CSV cité/BOM/CRLF, décimales non arrondies, lignes vides conservées, champs manquants ;
- limites, UTF-8 invalide, noms de colonnes absents/dupliqués, guillemets incomplets ;
- choix des colonnes, HR distincte de PULSE/PR, aperçu limité à cinq lignes ;
- empreinte des octets originaux, reçu d'un autre CSV refusé, compteurs/statuts
  incohérents refusés, rapport bloqué, réimport sans insertion ;
- vrais bilans C3-06/C3-07 et CSV BIDMC réel : **481 lignes**, SHA-256 concordant,
  premières HR **94, 94, 94, 92, 93**, dernier instant **480 s**.

Le test utilisant le CSV brut serait ignoré dans un clone sans `data/`, comme
annoncé dans le test ; il a bien été exécuté ici. Ces tests n'ouvrent aucune
connexion à PostgreSQL et n'écrivent aucune donnée métier.

### Vérification dans le navigateur

L'écran a été utilisé dans le navigateur réel avec sélection des fichiers locaux :

| Manipulation | Résultat observé |
| --- | --- |
| Ouvrir `/importation` | Formulaire bordeaux, état initial sans bilan fabriqué, backend disponible |
| Choisir le CSV BIDMC 01 | 481 lignes détectées, colonnes `Time [s]` / `HR`, aperçu des cinq valeurs réelles |
| Lire `docs/imports/c3-07-bidmc01.json` | Empreinte concordante, reçu historique séance 1, compteurs 481 / 481 / 0 |
| Choisir HR aussi comme colonne temporelle | Association invalide signalée, aperçu et ancien bilan retirés |
| Choisir le CSV construit `c3-06-backwards.csv`, puis le reçu BIDMC | Refus explicite pour empreinte différente ; aucun bilan de succès affiché |
| Lire ensuite `docs/imports/c3-07-blocked.json` | Fichier bloqué, erreur temporelle ligne 4, 4 lues / 3 candidates / 1 rejet, liaison sans empreinte signalée |
| CSV construit sans HR et son bilan C3-06 | Aucune substitution PULSE ; erreur bloquante « colonne obligatoire HR absente » et rejets affichés |
| CSV construit mixte et son bilan C3-06 | Cellules « Manquante » / `abc`, 7 / 4 / 3, trois motifs et avertissement temporel affichés |
| Largeurs de test 1280 puis 390 px | Panneaux côte à côte puis empilés, tableau lisible, aucun contenu essentiel coupé |

Aucune erreur ni alerte JavaScript dans la console au cours de ces contrôles.
Les dimensions temporaires du navigateur ont été réinitialisées après capture.

Captures réelles, sans retouche :

- [BIDMC 01 et reçu existant](captures/c3-08-importation-bidmc01.jpg).
- [Bilan bloqué sur un CSV construit](captures/c3-08-bilan-bloque.jpg).
- [Même reçu BIDMC sur écran étroit](captures/c3-08-importation-mobile.jpg).

**Légende conseillée pour la première capture :** « Interface React d'importation
CardioView : aperçu du CSV BIDMC 01 et consultation du reçu d'import C3-07 existant. »
Cette image ne prouve pas un nouvel import depuis React.

### Relecture PostgreSQL et santé

Le script de captures a réellement retourné les trois tables métier, V1 et V2
appliquées (`success=true`), deux clés étrangères et l'extrait des mesures.
Relations : **Utilisateur 1 → N Séance 1 → N Mesure**, avec créateur et séance
obligatoires du côté enfant. Les instructions détaillées de capture sont dans
[`captures-postgresql-pfa.md`](captures-postgresql-pfa.md).

Après les essais de l'interface, une dernière transaction SQL READ ONLY a retourné :

```text
utilisateurs = 1 ; seances = 1 ; mesures = 481
séance 1 : index_uniques = 481 ; temps_uniques = 481
ROLLBACK
```

Le point `http://127.0.0.1:5173/api/actuator/health`, via le proxy Vite vers Spring,
retourne réellement `{"status":"UP","groups":["liveness","readiness"]}`.
La connexion PostgreSQL du backend fonctionne. La base du projet n'a reçu aucune
écriture de ces contrôles.

## Éléments manquants pour un envoi serveur

Il reste à définir et implémenter les routes HTTP de validation et d'import
multipart, la correspondance des colonnes côté serveur, les réponses d'erreur
et la provenance, puis l'identité du créateur avec les règles de sécurité.
Ces éléments sont signalés comme manquants ; aucun chemin d'API n'est inventé
dans le frontend. Les services Java existants et leurs transactions pourront être
exposés par ces contrôleurs lorsque leur réalisation sera autorisée.

La livraison s'arrête pour validation de C3-08. Aucune étape suivante n'est lancée.
