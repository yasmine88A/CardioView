# C3-08B - Import CSV React vers Spring Boot

Livraison du **30 novembre 2026**, validee par Yasmine apres correction FileList et verification du bilan et du reimport dans son navigateur. Branche locale
`codex/c3-08b-import-react`, creee depuis `codex/c3-09-verifications` au commit
**9a31a30aa8a6faaf4b556a2d926ae6052c5c88b6**. Commit local C3-08B autorise apres les derniers controles. Aucun push ou merge autorise.

## Perimetre et references

BF3 (import), BF4 (bilan), BF1/BF2 (session et autorisations). Le guide Markdown
actualise est relu ; la maquette d'importation du rapport actuel en cinq chapitres
(figure 2.5, page PDF 19) est consultee visuellement. La palette bordeaux et la
mise en page fichier/bilan/apercu sont conservees, sans changement CSS.
Le diagramme UML, les contrats et la conception du rapport restent inchanges.
Les preuves de realisation relevent du chapitre 5 ; aucun fichier Overleaf,
LaTeX ou PDF n'est modifie et aucune capture illustrative n'est utilisee comme preuve.

Le backend et sa validation C3-06, ses transactions C3-07, sa securite C3-15 et
les tests C3-09 sont reutilises sans modification. Aucune migration nouvelle.

## Fonctionnement du code

1. La selection conserve le **File original**, en plus de l'apercu et de son
   empreinte. `FormData` transmet uniquement le champ `file` a
   `POST /api/seances/import` ; le proxy retire `/api`. Aucun CSV reconstruit,
   tri, remplacement de valeur ou renommage de colonne. Le navigateur definit
   lui-meme le Content-Type multipart et sa frontiere.
2. Le meme client que celui du fournisseur de session inclut les cookies,
   demande un jeton CSRF frais avant le POST et ne rejoue aucune ecriture.
   Seul le corps de l'erreur **422 de /seances/import** est conserve pour lire
   le bilan ; les autres details d'erreur ne sont pas exposes.
3. Le bilan reutilise le parseur existant : invariants de comptage, statut,
   lignes, motifs, empreinte et correspondance au CSV. Un refus 422 sans SHA-256
   est identifie comme reponse a l'envoi courant, sans pretendre a une
   concordance cryptographique. Les fichiers partiellement lus gardent leurs
   compteurs de prefixe ; les candidates valides ne sont pas des insertions.
4. Un verrou synchrone empeche les doubles clics avant tout await. La selection,
   les colonnes et la lecture de JSON sont bloquees pendant l'envoi. Les
   generations de lectures locales ignorent les anciens CSV/JSON. La fermeture
   de page annule le signal et ignore une reponse tardive. Une annulation client
   n'est jamais presentee comme l'annulation certaine d'un commit serveur.
5. Les bilans issus du serveur et ceux charges depuis un JSON historique ont
   des libelles et origines distincts. Leur lecture ne provoque pas d'import.

| Reponse | Comportement observe/teste |
| --- | --- |
| 201 / IMPORTED | Bilan reel, identifiant de seance et nombre de mesures enregistrees |
| 200 / ALREADY_IMPORTED | Meme seance, aucune nouvelle mesure |
| 422 / REJECTED | Bilan bloquant, compteurs, erreurs et motifs ; aucune seance partielle |
| 401 | Signal de session expiree existant, retour vers la connexion |
| 403 | Refus d'acces/CSRF explicite, sans nouvel envoi automatique |
| 400 / 413 | Parametres refuses / taille maximale explicites |
| Reseau, timeout, 5xx ou reponse incoherente | Resultat non confirme ; un import peut avoir ete enregistre, sans rejeu automatique |

Le backend accepte actuellement **Time [s] et HR** uniquement. Une autre
association reste limitee a l'apercu et bloque le bouton. PULSE/PR ne remplace
jamais HR. Aucun champ sourceReference ou createurId n'est invente ; le createur
est toujours determine par Spring Security. Le nom, l'archive et le SHA-256 du
fichier sont conserves par le backend existant.

## Fichiers crees ou modifies

| Fichier | Role |
| --- | --- |
| `frontend/src/pages/ImportPage.jsx` | Conservation du File, soumission, verrou, etats, annulation et generations de lecture |
| `frontend/src/lib/csvImport.js` | FormData original, validation du recu, lecture du bilan 422 et messages controles |
| `frontend/src/lib/httpClient.js` | Conservation ciblee du corps 422, session et CSRF existants conserves |
| `frontend/src/auth/AuthProvider.jsx` | Partage du client existant avec le formulaire, sans reconstruire la session |
| `frontend/src/components/ImportReportPanel.jsx` | Origine serveur/historique, succes, reimport, rejet et compteurs |
| `frontend/test/csv-import.test.js` | 12 nouveaux tests Node du connecteur et des erreurs |
| `frontend/spec/importation.test.jsx` | 17 nouveaux tests React des roles, du formulaire et des courses asynchrones |
| `scripts/Test-ReactImport.ps1` | Lecture des identifiants locaux en memoire, uniquement pour l'instance de test preparee |
| `scripts/test_react_import_http.mjs` | Utilise le connecteur frontend de production contre Vite/Spring/PostgreSQL reels |
| `docs/imports/c3-08b-test-results.json` | Comptages extraits des rapports et logs reels, controle SQL et limites |
| `docs/imports/c3-08b-http-checks.json` | 18 controles HTTP reels et statuts observes, sans secrets |
| `README.md`, `tests/README.md`, ce compte rendu | Etat actuel, procedures et limites |

## Tests effectivement executes

| Suite | Reussis | Echecs / erreurs / ignores finaux |
| --- | ---: | --- |
| Backend Maven, PostgreSQL reel et vrai Tomcat | 101 | 0 / 0 / 0 |
| Frontend Node | 71 | 0 / 0 / 0 |
| Frontend React/Vitest | 32 | 0 / 0 / 0 |
| Audit Python | 17 | 0 / 0 / 0 |
| **Total** | **221** | **0 / 0 / 0** |

29 nouveaux tests frontend (12 Node + 17 React), les autres conserves. Les tests
React utilisent un DOM jsdom et des reponses construites ; ils ne sont pas des
captures ni une execution automatique dans un navigateur graphique.

Le premier passage avait trois assertions d'identite du File en echec : fournir
un nom explicite a FormData cree un objet File enveloppe. L'envoi conserve
maintenant directement le File sans remplacement de son nom. La suite frontend
complete a ensuite reussi. **BUILD SUCCESS** Maven ; build Vite reussi, 40 modules.
Java **21.0.10** ; aucun ajout ni mise a niveau de dependance.

Commandes executees depuis la racine :

```powershell
$env:TEST_POSTGRES_PORT='55434'
docker compose -p cardioview-c3-08b-tests --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsv=(Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -o -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsv"
npm --prefix frontend test
npm --prefix frontend run build
python -m unittest discover -s tests/data_audit -v
```

Le nom de base des fixtures reste garde avant nettoyage. Les ecritures de tests
visent exclusivement **cardioview_test_c3_07 sur 55434**, dans le conteneur
`cardioview-c3-08b-tests-postgres-test-1` en tmpfs. Ne pas relancer le nettoyage de
ces tests pendant une verification manuelle utilisant cette meme base.
Pour une regression parallele, utiliser un autre projet Compose et un autre
TEST_POSTGRES_PORT, en conservant ce nom de base de test garde.

## Verification HTTP et SQL reelle

Apres les suites, une instance de verification distincte est demarree :

- Spring Boot : **127.0.0.1:8081**, argument explicite
  `--spring.datasource.url=jdbc:postgresql://127.0.0.1:55434/cardioview_test_c3_07`.
- Vite : **localhost:5174**, proxy processuel vers 8081. `.env` est inchange.
- Comptes de demonstration copies dans cette base avec leurs hashes et leurs
  roles, sans modifier les originaux ni afficher ou ecrire un mot de passe.
  Identifiants SQL reserves >= 10000, controles avant tout import par le script.
- Vite refuse initialement une seconde instance du projet ; le lancement de
  verification utilise l'option locale `--bypass-lock` pour permettre deux ports.

La commande suivante reutilise les credentials Windows chiffres existants et
transmet les secrets uniquement par stdin, jamais par un argument ou une preuve :

```powershell
.\scripts\Test-ReactImport.ps1
```

Prerequis : instance isolee et comptes copies prepares dans cette livraison ;
`tmp/c3-08b/test-accounts-public.json` associe logins et ID de test, sans secret.
Le script refuse les autres ports et tout profil dont l'ID ne correspond pas a
la copie reservee. Il n'autorise aucun import sur les ports metier 8080/5173.
Le petit adaptateur de cookies du script reproduit le transport d'un navigateur ;
le formulaire React est couvert separement par les tests DOM.

**18 controles reussis**, distincts des 221 tests : les deux roles se connectent,
importent le CSV technique via le vrai connecteur frontend et le proxy, relisent
leur bilan, reimportent sans doublon, refusent un fichier bloque, l'absence CSRF,
un bilan etranger et l'acces apres deconnexion. Les statuts 201/200/422/401/403
figurent dans la preuve HTTP. Les fichiers de ce parcours sont construits et ne
sont pas des mesures de patients.

La SQL relue confirme **2 nouvelles seances de test**, une par role, chacune
avec **6 lignes lues, 3 rejets et 3 mesures**. Index **0,3,5**, temps **0,3,6**,
HR **94,95,97** ; archive exacte, SHA-256 et bilan coherents. Aucun ajout au
reimport et aucune seance pour le fichier bloque.

**Base metier 55432 :** toujours **1 seance et 481 mesures**. La comparaison
avant/apres des instantanes READ ONLY des cinq tables est identique, y compris
les comptes et roles ; V1/V2/V3 restent reussies. Aucun import automatique ni
nettoyage ne vise cette base. Les exports et empreintes complets restent locaux.

## Verification manuelle dans le navigateur

L'instance isolee est laissee demarree pour Yasmine :
**http://localhost:5174/connexion**. Utiliser localhost, distinct de 127.0.0.1,
evite de partager le cookie de session avec l'application metier.

1. Se connecter avec `demo-responsable` et son mot de passe deja connu.
2. Choisir `tests/fixtures/csv/c3-06-mixed.csv` (cas technique construit).
3. Garder **Time [s] / HR**, puis cliquer **Verifier et importer**.
4. Attendre le bilan serveur : ce fichier contient 7 lignes, 4 valides et 3
   rejetees ; les motifs et l'avertissement temporel doivent apparaitre.
5. Cliquer a nouveau : fichier deja importe, aucune nouvelle mesure.
6. Choisir `tests/fixtures/csv/c3-06-backwards.csv` : import refuse, aucune seance
   creee pour ce fichier ; les candidates ne sont pas des insertions.
7. Lire un JSON historique correspondant au CSV choisi pour observer le libelle
   distinct. Sa lecture n'envoie rien.
8. Se deconnecter puis refaire le parcours avec `demo-operateur`.

Ces manipulations manuelles restent a effectuer par Yasmine ; elles ne sont pas
revendiquees comme des captures deja prises. **Ne pas faire ces essais sur
127.0.0.1:5173**, relie a la base metier 55432. Les serveurs 5173/8080 existants
sont conserves ; les nouveaux serveurs 5174/8081 et le PostgreSQL de test restent
actifs pour cette verification.

## Preuves locales et limites

`tmp/c3-08b/` contient logs backend/frontend, premiers et derniers passages,
instantanes avant/apres, verification SQL de test et PID des serveurs.
Tout reste ignore par Git. Les deux JSON synthetiques sous `docs/imports` ne
contiennent ni identifiant de session, ni jeton CSRF, ni password/hash de compte.
Les anciennes preuves C3-09/C3-17 ne sont pas reecrites.

L'API limite toujours les colonnes a Time [s]/HR ; certains fichiers mal formes
sont refuses localement avant envoi. Un delai reseau ne prouve pas l'absence de
commit serveur ; l'utilisateur choisit de reessayer et le backend reste idempotent.
L'avertissement Flyway existant sur PostgreSQL 18 est conserve ; migrations et
tests reussissent. Aucune simulation, execution, WebSocket, historique complet
ni analyse ARIMA/XGBoost ajoutee.

**C3-08B validee. Enregistrement local autorise ; aucune autre tache commencee.**


## Correctif apres essai navigateur - 30 novembre 2026

Le bouton pouvait etre actif alors qu'aucun POST ne partait. `chooseCsv(files)`
relisait `files[0]` apres `await readCsvFile(...)`. Or le gestionnaire de selection
vide immediatement le champ avec `event.target.value = ''` : le FileList natif
est alors vide. Les donnees d'apercu etaient disponibles, mais `sourceFile.current`
recevait undefined et la garde de soumission retournait sans creer de FormData.

**Cause confirmee dans Chromium integre** par une page temporaire de diagnostic,
sans authentification ni transmission du fichier : selection de c3-06-mixed.csv,
1 fichier avant remise a zero, 0 apres, reference issue de la liste absente,
reference File capturee avant l'attente toujours valide (81 octets).

Le correctif de production est limite a `ImportPage.jsx` : capturer
`const originalFile = files[0]` avant l'attente, puis utiliser cette reference
pour la lecture et le stockage dans la ref. Aucun changement d'architecture,
de parseur de bilan, de securite, de CSS ou de backend.

Deux regressions React, une par role, vident une liste vivante pendant une lecture
retardee. Avant correctif : les deux echouent, bouton actif et 0 POST. Apres
correctif : POST unique avec le File exact et bilan du CSV reel 7/4/3 affiche.
Les anciens tests injectaient un tableau statique de fichiers, qui ne se vidait
pas comme le FileList du navigateur.

**Derniere execution : 71 tests Node + 34 tests React = 105 tests frontend
reussis**, aucun echec ni ignore, build Vite reussi. Le backend n'est pas modifie
et sa suite destructive sur la base ephemere n'est pas relancee sur la base de
verification manuelle afin de conserver ses comptes et seances. Les anciens
resultats 221 de la livraison initiale sont historiques, pas une nouvelle execution.

Le script HTTP utilise desormais les octets exacts de c3-06-mixed.csv et accepte
un premier resultat IMPORTED ou ALREADY_IMPORTED, suivi d'un reimport sans ajout.
**18 controles HTTP reels reussis** pour les deux roles, sur 55434 seulement :
201/200 avec 7 lignes lues, 4 candidates valides, 3 rejetees ; motifs MISSING_VALUE,
NON_NUMERIC_VALUE, DUPLICATE_TIME ; 422 pour le fichier bloque ; 403 sans CSRF
ou pour bilan etranger ; connexion et deconnexion. Les preuves ne conservent que
la presence du cookie/jeton, jamais leur valeur. La SQL confirme 4 mesures par
seance, index 0/3/5/6, temps 0/3/4/6 et HR 94/95/96/97, sans doublon au reimport.

Le message exact « Le JSON ne contient pas un bilan CardioView coherent » vient
du lecteur de bilans JSON historiques. Il n'explique pas l'absence de POST : le
bilan serveur du fichier de 7 lignes est accepte par le parseur existant.
Aucun assouplissement de validation JSON n'est effectue sans defaut confirme.

L'URL http://localhost:5174/connexion est verifiee dans le navigateur integre.
Yasmine confirme avoir teste le formulaire sur 5174 : bilan reel 7/4/3 avec
motifs visibles, puis reimport sans nouvelle mesure. Cette validation visuelle
est attribuee a l'utilisatrice ; le diagnostic FileList natif et les controles
React, HTTP et SQL ci-dessus ont ete executes par Codex. Les 481 mesures principales et les cinq
tables metier sont identiques a l'instantane de debut de ce correctif.
Les raccourcis locaux ajoutes par Yasmine restent conserves et hors du correctif.

Preuves : `docs/imports/c3-08b-fix-results.json`,
`docs/imports/c3-08b-fix-http-checks.json`. Logs avant/apres et page temporaire
sous `tmp/c3-08b-fix` et `frontend/tmp`, ignores par Git.


## Derniers controles avant enregistrement local

71 tests Node et 34 tests React reexecutes : **105 reussis**, aucun echec, erreur
ou ignore. Build Vite reussi. Les derniers passages ont revele des delais trop
courts et une attente du formulaire avant restauration de session dans les tests ;
les attentes ont ete synchronisees, sans changer l'application. Le polling des
boutons est simplifie et les delais des assertions/cas sont coherents (5 s/15 s).
Le calcul SHA-256 reel, les controles CSRF et toutes les assertions restent actifs.

Les **18 controles HTTP reels** sont reexecutes avec les deux roles sur 55434.
Le fichier exact est deja importe : HTTP 200, meme seance, zero nouvelle mesure,
bilan 7/4/3 et motifs conserves. Les etats 401/403/422 sont encore verifies.
Les instantanes avant/apres des cinq tables sont identiques sur les deux bases :
aucune duplication de test ; PostgreSQL principal conserve 1 seance et 481 mesures.
La suite backend d'integration qui nettoie ses fixtures n'est pas relancee sur
la base de verification manuelle ; le backend n'a pas change. Ses 101 tests
anterieurs sont distingues de cette derniere execution frontend/HTTP.

Les preuves finales sont dans `docs/imports/c3-08b-final-checks.json`. Les captures
et fichiers prives, journaux, donnees brutes, caches chiffres et outils temporaires
restent hors Git. Les deux raccourcis crees par l'utilisatrice sont conserves et
ne font pas partie du commit. Auteur et committer du nouveau commit doivent
utiliser l'adresse GitHub noreply. Aucun push, merge ou changement du rapport.
