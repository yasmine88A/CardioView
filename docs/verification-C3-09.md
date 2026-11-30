# C3-09 - Verification complementaire de l'import et du stockage

Controle execute le **30 novembre 2026**, dans `CardioView-travail`, sur la
branche locale `codex/c3-09-verifications`, creee depuis `main` (`8b2b6ed`).
Aucun commit, push ou merge realise. Le dossier original est conserve.

## Objectif et references

Verifier BF3 (import CSV), BF4 (bilan) et la conservation transactionnelle des
mesures. Ces preuves de realisation sont destinees au **chapitre 5** du rapport
actualise en cinq chapitres. Aucun document Overleaf, PDF ou LaTeX modifie.

References consultees : guide mis a jour fourni dans Codex, rapport
`CardioView_Rapport_5_Chapitres_ARIMA_XGBoost.pdf` (notamment sections 3.2,
3.4/figure 3.1, 3.5 et 5.2), cahier `PFA_Suivi_Cardiaque_Corrige.pdf`, code reel
et comptes rendus C3-05/06/07/08/15/16/17. Le cahier disponible conserve son
ancien plan academique ; les resultats presentes ici suivent le dernier rapport
et son chapitre 5. Aucun changement UML ou de modele de donnees necessaire.

## Inventaire avant ajout

| Controle deja present | Preuve existante reutilisee |
| --- | --- |
| Lecture CSV, distinction HR/PR, donnees manquantes/non numeriques, temps, doublons, limites et compteurs | 17 tests Python d'audit ; 31 tests Java du validateur ; CLI et fichier BIDMC reel |
| Conservation exacte des 481 lignes et de leur provenance, rejets et index source | `CsvImportIntegrationTest` C3-07, comparaison independante `verify_stored_bidmc.py` |
| Blocage global, unicites SQL, reimport, concurrence, precision decimale | 14 cas PostgreSQL C3-07 existants |
| Rollback reel apres une premiere insertion | Trigger de test et assertions sans transaction englobante de test |
| Authentification, deux roles, CSRF, createur impose par la session, bilan prive | Suites C3-15 et 13 cas HTTP reels C3-17 |
| Apercu CSV, bilans et routes React protegees | 59 tests Node et 15 tests React existants |

Ces controles sont conserves et reexecutes, sans reconstruire le validateur,
l'importateur, l'authentification ni l'interface.

## Controles manquants ajoutes

1. **Bilan avec rejets, via vrai HTTP, pour chacun des deux roles** : un CSV
   construit contient 6 lignes, dont 3 acceptees et 3 rejetees (HR absente,
   non numerique, instant duplique). Le test verifie les motifs et leurs lignes,
   l'avertissement de lacune, les index conserves `0,3,5`, les temps `0,3,6`,
   les HR `94,95,97`, les octets du CSV et son SHA-256. Le JSONB relu par SQL,
   le GET du bilan et le reimport doivent restituer le meme bilan. Le reimport
   ne cree ni seance ni mesure supplementaire. **Deux nouveaux cas JUnit.**
2. **Rollback tardif avec historique preexistant** : une premiere seance de
   test est commitee. Un autre CSV de 100 lignes provoque une erreur a l'index
   74, apres constat de 74 mesures deja inserees dans sa transaction, au-dela
   du premier batch Hibernate de 50. Aucune nouvelle seance/mesure ne subsiste ;
   le compte et le contenu SQL de la premiere seance restent identiques.
   **Un nouveau cas JUnit.** Le trigger existant est mutualise avec le premier
   test de rollback au lieu de recopier son mecanisme.
3. **Export coherent en lecture seule** : le nouveau SQL rassemble provenance,
   bilan et mesures d'une seance dans un instantane `REPEATABLE READ READ ONLY`,
   termine par `ROLLBACK`. Temps et HR sont exportes comme chaines decimales
   pour eviter un passage par un flottant JSON. Il reutilise la comparaison
   Python C3-07 et ne contient aucune commande d'import.

## Fichiers crees ou modifies

| Fichier | Explication |
| --- | --- |
| `backend/src/test/java/ma/emsi/cardioview/backend/auth/AuthenticationHttpE2eTest.java` | Ajout du parcours bilan/rejets/relecture/reimport pour les deux roles, sur vrai Tomcat et PostgreSQL de test |
| `backend/src/test/java/ma/emsi/cardioview/backend/importation/CsvImportIntegrationTest.java` | Rollback tardif et preservation d'un historique ; trigger de panne partage |
| `frontend/spec/authentication.test.jsx` | Attente `waitFor` de l'effacement asynchrone du champ mot de passe dans le test existant ; assertion de securite conservee |
| `database/export-bidmc-readonly.sql` | Export parametre par `seance_id`, strictement en lecture seule ; aucune identite ou hash de mot de passe expose |
| `docs/imports/c3-09-test-results.json` | Resultats agreges depuis les vrais XML Surefire et sorties frontend/Python, port et limites |
| `docs/imports/c3-09-stored-verification.json` | Resultat reel de comparaison des 481 mesures et controles du bilan, sans export complet des mesures |
| `tests/README.md` et ce compte rendu | Perimetre, commandes, limites et preuves |

**Aucun fichier de production Java/React, migration ou dependance modifie.**

## Resultats reellement observes

| Suite | Reussis | Echecs / erreurs / ignores finaux |
| --- | ---: | --- |
| Backend Java, dont 15 tests HTTP reels et 15 tests d'import PostgreSQL | 101 | 0 / 0 / 0 |
| Frontend Node | 59 | 0 / 0 / 0 |
| Frontend React/Vitest | 15 | 0 / 0 / 0 |
| Audit Python existant | 17 | 0 / 0 / 0 |
| **Total** | **192** | **0 / 0 / 0** |

La reference Java/React passe de **172 a 175** avec trois nouveaux cas JUnit.
Les **17 tests Python existants**, reexecutes ici, donnent 192 au total ; ils
ne sont pas annonces comme de nouveaux tests. Les controles SQL ci-dessous ne
sont pas additionnes au nombre de tests automatises.

Maven : **BUILD SUCCESS**, Java **21.0.10**, paquet backend produit avec succes.
PostgreSQL de test : conteneur distinct `cardioview-c3-09-tests-postgres-test-1`,
port **55434**, base **cardioview_test_c3_07**, stockage tmpfs. Le nettoyage des
fixtures reste garde par le nom de base. Aucun test d'ecriture ne vise 55432.
Le seul conteneur de cette execution est maintenant arrete, sans suppression.

Le premier passage frontend a donne 59 tests Node reussis, puis 14/15 React :
l'alerte du store etait rendue avant la mise a jour locale qui efface le champ.
Le test verifie maintenant cet effacement avec `waitFor`, sans attente fixe et
sans modification du composant. La suite frontend complete a ensuite reussi.
Les traces SQL de panne aux index 1 et 74 sont attendues dans les tests de
rollback et ne correspondent pas a des echecs de la suite.

Journaux locaux ignores par Git : `tmp/c3-09/backend-tests.log`,
`frontend-tests.log` (premier passage), `frontend-tests-final.log`,
`python-tests.log`. Les preuves synthetiques JSON sous `docs/imports` sont
versionnables ; exports complets et instantanes restent sous `tmp/c3-09`.

## Verification de la base metier, sans import

PostgreSQL existant sur **127.0.0.1:55432**, volume existant conserve.
La comparaison independante avec le CSV local donne **16/16 controles reussis**
(chaque HR, temps, index, ligne source, provenance, SHA-256 et archive).
Cinq controles complementaires reussissent : bilan complet/exploitable,
compteurs du bilan identiques aux colonnes SQL, acceptees identiques aux mesures,
liste des rejets coherente avec son compteur et nom du fichier conserve.

- Seance historique **1**, source **IMPORTED**, **481 mesures**.
- Premiere mesure : temps **0 s**, **94 bpm** ; derniere : **480 s**, **90 bpm**.
- Aucun doublon d'index ou d'instant ; **481** valeurs distinctes pour chacun.
- **3 utilisateurs**, **2 roles**, **2 associations**, **1 seance**, **481 mesures**.
- Migrations **V1, V2, V3** reussies et inchangees.
- Empreintes des lignes des cinq tables metier identiques avant/apres les tests,
  y compris l'identite technique et les comptes de demonstration. Aucune ecriture
  metier ni reimport par ces controles. Les instantanes complets restent prives.

L'avertissement Flyway existant sur PostgreSQL 18 reste present ; aucune mise a
niveau de dependance n'est ajoutee. Les migrations et les tests PostgreSQL ont
reellement reussi avec la version utilisee.

## Reproduire les suites

Depuis la racine de `CardioView-travail`, avec les dependances deja installees :

```powershell
$env:TEST_POSTGRES_PORT='55434'
docker compose -p cardioview-c3-09-tests --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsv=(Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -o -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsv"
docker stop cardioview-c3-09-tests-postgres-test-1
python -m unittest discover -s tests/data_audit -v
npm --prefix frontend test
```

Le mode Maven `-o` utilise le cache local present. N'ajouter aucune propriete
`cardioview.securityEvidence` pointant sur les anciennes preuves C3-17 : elles
ont ete conservees sans reecriture.

## Reproduire la comparaison en lecture seule

Le CSV source doit etre celui conserve localement, sans nouvel import.
Le conteneur metier existant doit etre demarre. Depuis PowerShell :

```powershell
$null=New-Item -ItemType Directory -Path tmp/c3-09 -Force
Get-Content database/export-bidmc-readonly.sql -Raw | docker exec -i cardioview-postgres-1 psql -X -q -U cardioview -d cardioview -A -t -v ON_ERROR_STOP=1 -v seance_id=1 > tmp/c3-09/stored-export.json
$cardioExport=Get-Content tmp/c3-09/stored-export.json -Raw | ConvertFrom-Json
$cardioExport.metadata | ConvertTo-Json -Depth 20 | Set-Content tmp/c3-09/stored-metadata.json -Encoding utf8
$cardioExport.measurements | Export-Csv tmp/c3-09/stored-measures.csv -NoTypeInformation -Encoding utf8
python scripts/verify_stored_bidmc.py data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv tmp/c3-09/stored-measures.csv tmp/c3-09/stored-metadata.json --output tmp/c3-09/source-comparison.json
```

Le comparateur historique conserve son etiquette C3-07 ; il est reutilise sans
copier son code. Le bilan complet exporte permet egalement de controler les
cinq invariants complementaires decrits ci-dessus. Ne pas versionner la sortie
complete de l'export ni des instantanes de comptes.

## Disponibilite en fin de controle

PostgreSQL metier reste **healthy sur 55432**. Le conteneur de test C3-09 est
arrete. Le backend de developpement sur 8080 et Vite sur 5173 sont actuellement
arretes ; ils n'ont pas ete relances pour cette tache de verification. Les tests
HTTP ont utilise un vrai Tomcat sur port aleatoire, arrete a la fin de Maven.
Aucune verification visuelle d'interface n'est revendiquee pour C3-09.

## Limites et validation attendue

Le bouton React reste desactive : **C3-08B n'est pas commencee**. Les canaux
WebSocket ne sont pas implementes ; les tests d'abonnement restent reportes.
Aucune execution, simulation, relecture, analyse ARIMA/XGBoost ni metrique de
modele ajoutee. Aucune nouvelle capture d'interface n'est necessaire pour ces
changements de tests ; aucune maquette n'est presentee comme preuve.

**Arret apres C3-09 et attente de validation de Yasmine.**
