# C3-06 — Validation des CSV et bilan

## Périmètre livré

La tâche C3-05 a été explicitement validée par Yasmine. C3-06 ajoute le mécanisme
de validation dans le backend Java et un bilan lisible en JSON : colonnes, valeurs,
doublons, cohérence temporelle, lignes lues/acceptées/rejetées et motifs.

Le service et la commande locale ne se connectent pas à PostgreSQL. Aucune entité
JPA, aucun repository, aucune migration métier et aucune écriture de mesure ou
de séance ne sont ajoutés. **C3-07 n'est pas commencée.** Les routes métier restent
fermées et le formulaire React reste réservé à C3-08.

## Fichiers créés ou modifiés

Les fichiers Java ci-dessous sont dans
`backend/src/main/java/ma/emsi/cardioview/backend/csv/`.

| Fichier | Rôle |
| --- | --- |
| `CsvValidationService.java` | Lecture UTF-8/CSV, contrôles, classification des problèmes et compteurs |
| `CsvIssue.java` | Codes stables, messages en français, colonne et lignes concernées |
| `RejectedCsvRow.java` | Une ligne rejetée avec un ou plusieurs motifs |
| `ValidatedCsvRow.java` | Candidate temporaire en mémoire, sans identité ni persistance |
| `CsvValidationReport.java` | Bilan avec invariants de comptage et indicateurs de lecture/exploitabilité |
| `CsvValidationResult.java` | Séparation du bilan et des données utilisables ; liste vide si blocage global |
| `CsvValidationCli.java` | Exécution du même service sans démarrer Spring ; sortie JSON et codes de retour |
| `backend/pom.xml` | Apache Commons CSV 1.14.1 ; classe principale Spring Boot explicitée pour conserver l'application serveur |
| `scripts/Validate-Csv.ps1` | Préparation du classpath Maven et lancement de la commande en UTF-8 |
| `backend/src/test/.../csv/*Test.java` | Tests du service, de la commande et du fichier réel C3-05 |
| `backend/src/test/.../BootstrapTest.java` | Vérification du nouveau bean Spring dans le profil de test sans datasource |
| `tests/fixtures/csv/` | Trois fichiers construits et leur notice, sans données patient |
| `docs/validation/` | Quatre bilans JSON réellement générés |
| `docs/validation-csv.md` | Contrat détaillé, règles, champs, limites et commandes |
| `README.md`, `docs/decisions.md`, `tests/README.md` | État du projet, choix techniques et commandes actualisés |

## Explication des parties importantes

Le service est sans état partagé : chaque appel possède ses listes et ses
compteurs. Apache Commons CSV traite les champs cités, les virgules et les retours
à la ligne à l'intérieur des champs. La lecture UTF-8 refuse les octets invalides
au lieu de les remplacer par un caractère de substitution.

Les règles de C3-05 sont reprises : espaces d'en-tête, HR distincte de PULSE/PR,
marqueurs de valeur absente, absence d'imputation et comparaison décimale des temps.
Le validateur ajoute les règles d'acceptation annoncées : temps non négatif et HR
strictement positive, sans plage clinique supérieure imposée.

`BigDecimal` et un `TreeMap` identifient un même instant même si son écriture varie
(`1`, `1.00`, `1e0`). Un retour avant le plus grand temps déjà observé bloque le
fichier ; il n'est jamais corrigé par un tri. Les trous et pas irréguliers sont
signalés en avertissement, sans créer de mesures.

Chaque ligne rejetée est comptée une fois, même avec plusieurs motifs. Le bilan
vérifie **`rowsRead = rowsAccepted + rowsRejected`**. `rowsAccepted` désigne des
candidates valides individuellement, jamais des insertions. `canProceed=false`
empêche de transmettre toute mesure utilisable depuis un fichier bloqué, même
si son bilan compte encore des candidates. `allRowsRead=false` indique que les
compteurs ne couvrent qu'un préfixe réellement examiné.

Le [contrat](validation-csv.md) documente les règles complètes, les limites de
10 Mio / 100 000 lignes et le sens des avertissements.

## Tests Java réellement exécutés

Commande lancée depuis la racine avec le JDK 21 :

```powershell
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend verify "-Dcardioview.csv=$cardioCsvPath"
```

La phase de tests a terminé avec **40 tests, 0 échec, 0 erreur, 0 ignoré** :

| Classe | Tests exécutés | Résultat |
| --- | --- | --- |
| `CsvValidationServiceTest` | 31 | Réussis |
| `CsvValidationCliTest` | 4 | Réussis |
| `CsvReferenceFileTest` | 1 | Réussi sur le vrai CSV et le rapport C3-05 |
| `BootstrapTest` | 4 | Réussis, dont les 3 contrôles existants |

Couverture : colonnes obligatoires/ambiguës, HR distincte de PULSE, BOM et champs
cités, absences et nombres invalides, limites numériques, doublons, temps en
arrière, lacunes, compteurs, erreurs de structure/lecture/UTF-8, limites de taille,
fermeture du flux, absence d'état entre fichiers, bilans JSON et protection de la source.
Le test réel vérifie d'abord le SHA-256 contre le rapport C3-05 validé, puis le bilan Java.

Les tests unitaires sont construits et ne représentent pas des données patient.
Le test du fichier réel n'est activé que si `cardioview.csv` est renseigné ; il a
bien été activé pour les résultats ci-dessus. Le profil Spring de test exclut
datasource, JPA et Flyway. Aucun test de cette suite ne requiert PostgreSQL.

## Fabrication du paquet et incident Windows résolu

Après les 40 tests réussis, la première commande `verify` a **échoué pendant le
reconditionnement du JAR**, verrouillé par le backend CardioView encore lancé.
Ce n'était pas un échec de test. Le seul processus backend lancé précédemment
pour CardioView a été identifié, arrêté, puis le paquet a été reconstruit :

```powershell
mvn -B -pl backend -DskipTests package dependency:build-classpath -Dmdep.outputFile=target/csv-validation-classpath.txt
```

Résultat : **BUILD SUCCESS**. Cette seconde commande n'a pas réexécuté les tests.
Le backend a été relancé ensuite. Un contrôle HTTP réel a confirmé **UP** sur
`http://127.0.0.1:8080/actuator/health` et sur le proxy React
`http://127.0.0.1:5173/api/actuator/health`. L'interface bordeaux n'a pas été modifiée.

Pour relancer seulement les tests pendant que ce JAR est utilisé, remplacer
`verify` par `test`. Pour refaire le paquet, libérer d'abord le JAR utilisé.

## Régression C3-05

Commande exécutée :

```powershell
python -m unittest discover -s tests/data_audit -v
```

Résultat : **17 tests, tous réussis (`OK`)**. Le code Python validé de C3-05
n'a pas été modifié. Son audit réel et son empreinte servent de référence au test Java.

## Bilans réellement produits par la commande Java

Commande exécutée sur le CSV réel, via le script livré :

```powershell
.\scripts\Validate-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/validation/c3-06-bidmc01.json
```

Les trois exemples construits ont aussi été exécutés avec `CsvValidationCli`
et le même classpath. Leurs codes de sortie ont été vérifiés.

| Source | Lues | Candidates acceptées | Rejetées | Erreurs bloquantes | Avertissements | `canProceed` | Code CLI |
| --- | --- | --- | --- | --- | --- | --- | --- |
| BIDMC 01 réel | 481 | 481 | 0 | 0 | 0 | true | 0 |
| Exemple construit `mixed` | 7 | 4 | 3 | 0 | 1 | true | 0 |
| Exemple construit `backwards` | 4 | 3 | 1 | 1 | 0 | false | 1 |
| Exemple construit `missing-hr` | 2 | 0 | 2 | 1 | 0 | false | 1 |

Tous ces fichiers ont été lus intégralement (`allRowsRead=true`). Les tests
automatisés couvrent séparément les lectures incomplètes.

Dans `mixed`, les motifs sont :

- ligne 3 : `MISSING_VALUE`, colonne HR ;
- ligne 4 : `NON_NUMERIC_VALUE`, colonne HR ;
- ligne 6 : `DUPLICATE_TIME`, instant déjà rencontré ligne 5 ;
- avertissement ligne 8 : `TIME_GAP`, de 4 à 6 secondes.

Dans `backwards`, la ligne 4 revient de 2 à 1 seconde : `BACKWARDS_TIME` est à la
fois un motif de rejet de ligne et une erreur globale. Les 3 candidates restent
comptées pour décrire le fichier, mais le résultat ne remet **aucune mesure utilisable**.
Dans `missing-hr`, `MISSING_COLUMN` vise HR ; toutes les lignes lisibles sont
rejetées avec `INVALID_HEADER`, sans substitution par PULSE.

Bilans enregistrés : [réel](validation/c3-06-bidmc01.json),
[mixte construit](validation/c3-06-mixed.json),
[désordre construit](validation/c3-06-backwards.json),
[HR absente construit](validation/c3-06-missing-hr.json).

Le SHA-256 du CSV source a été recontrôlé après exécution et reste :

```text
27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5
```

L'affichage du script PowerShell a aussi été vérifié après fixation de l'encodage
standard de la JVM à UTF-8 ; le bilan fichier est écrit en UTF-8 explicitement.

## Git et arrêt de périmètre

C3-05 validée a été enregistrée dans le commit local **`c6405f5`**, puis
`git switch -c codex/c3-06-validation-csv` a créé la branche courante. Les changements
C3-06 restent à examiner, sans commit de cette tâche. `main` n'a pas été modifiée.

Aucun push GitHub, aucune modification du rapport LaTeX et aucun début de C3-07.
Le résultat attend la validation de Yasmine.
