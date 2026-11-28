# C3-05 — Lecture et audit du premier CSV PhysioNet

## Objectif et périmètre

Prochaine tâche numérotée après C3-01 à C3-04 dans le guide corrigé : lire un
échantillon puis le CSV entier, identifier le temps et HR, contrôler ordre,
doublons, lacunes et valeurs absentes/non numériques. Cette tâche prépare BF3/BF4,
sans réaliser leur API, leur bilan d'import ni leur persistance.

La section 3.1 a été explicitement validée par Yasmine, y compris l'affichage
bordeaux et le backend disponible. Ce travail ne change ni les maquettes, ni
les classes du diagramme UML, ni les services applicatifs démarrés.

## Source et intégrité

- Dataset : [BIDMC v1.0.0, PhysioNet](https://physionet.org/content/bidmc/1.0.0/).
- CSV officiel : [bidmc_01_Numerics.csv](https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv).
- Manifeste : [SHA256SUMS.txt](https://physionet.org/files/bidmc/1.0.0/SHA256SUMS.txt).
- Licence indiquée sur la page officielle : [Open Data Commons Attribution v1.0](https://physionet.org/content/bidmc/view-license/1.0.0/).
- Le fichier `LICENSE` d'origine est conservé à côté du manifeste local. Les
  références bibliographiques sont dans le README.

Le fichier fait **7 644 octets**. Son empreinte calculée correspond à l'entrée
officielle `bidmc_csv/bidmc_01_Numerics.csv` :

```text
27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5
```

Le téléchargement a été exécuté puis le script a été relancé. Le fichier local
a été conservé et son empreinte à nouveau vérifiée. Les données brutes restent
ignorées par Git dans `data/physionet/bidmc/1.0.0/`.

## Fichiers et fonctionnement du code

| Fichier | Rôle |
| --- | --- |
| `scripts/Get-BidmcSample.ps1` | Téléchargement ciblé, comparaison SHA-256 et conservation du CSV existant |
| `scripts/audit_bidmc_csv.py` | Audit hors ligne avec la bibliothèque standard Python |
| `tests/data_audit/test_audit_bidmc_csv.py` | Cas techniques construits indépendamment des données PhysioNet |
| `docs/audits/c3-05-bidmc01.json` | Résultats détaillés produits par l'exécution réelle |
| `docs/audits/c3-05-bidmc01.md` | Compte rendu lisible généré depuis les mêmes résultats |
| `README.md`, `docs/decisions.md`, `tests/README.md` | Commandes, périmètre et choix techniques mis à jour |

L'outil lit une fois les octets du CSV, calcule leur SHA-256 puis analyse ce même
contenu avec `csv.reader`. Les en-têtes originaux sont conservés ; leurs espaces
extérieurs sont ignorés uniquement pour identifier les colonnes. Une colonne
HR absente ne déclenche jamais un remplacement par PULSE/PR.

`read_number` distingue cellules absentes, textes non numériques et valeurs non
finies. Les temps et la cadence sont comparés avec `Decimal` pour éviter les
erreurs binaires sur un pas décimal. Un dictionnaire mémorise le premier passage
de chaque instant pour détecter aussi les doublons non consécutifs.

Les retours en arrière sont cherchés dans l'ordre d'origine. Le tri d'instants
uniques sert seulement à compter les trous internes sur la grille attendue.
Si les instants ne partagent pas une grille régulière, le nombre exact de points
manquants est laissé indéterminé. Les absences de HR restent distinctes des trous
temporels. Aucun fichier nettoyé n'est produit et aucun accès PostgreSQL n'a lieu.

## Vérification sur le fichier réel

Commande exécutée depuis la racine :

```powershell
.\scripts\Get-BidmcSample.ps1
python scripts/audit_bidmc_csv.py data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv --checksum-file data/physionet/bidmc/1.0.0/SHA256SUMS.txt --output docs/audits/c3-05-bidmc01.json --markdown docs/audits/c3-05-bidmc01.md
```

Résultat : code de sortie **0**, **481 lignes lues, 0 constat, 0 lacune temporelle**.

| Contrôle | Résultat réellement observé |
| --- | --- |
| En-tête | `Time [s], HR, PULSE, RESP, SpO2` |
| Colonnes utilisées | `Time [s]` et `HR` |
| Nombre de mesures | **481**, hors en-tête |
| Temps | **0 à 480 secondes**, bornes incluses |
| Étendue temporelle | **480 secondes**, soit 8 minutes |
| Cadence observée | **480 transitions de 1 seconde** |
| Doublons temporels / retours en arrière | **0 / 0** |
| Trous temporels internes / HR absentes | **0 / 0** |
| Valeurs non numériques ou non finies dans le temps ou HR | **0** |
| Nombre de colonnes incorrect | **0** |
| Minimum / maximum HR | **88 / 95 bpm** |
| Moyenne descriptive HR | **91,318087 bpm** (arrondie, aucune métrique de modèle) |

À `t=0`, le fichier contient **HR=94** et **PULSE=93** : les variables sont bien
distinctes. Les cinq premières et les cinq dernières lignes figurent dans le
rapport généré. Les 481 points incluent les deux bornes ; ne pas remplacer ce
nombre par les valeurs illustratives des maquettes.

Un second calcul indépendant avec `csv.DictReader` a confirmé le nombre de lignes,
les bornes temporelles, tous les pas d'une seconde, les extrema HR et le SHA-256.
Ces résultats portent sur ce seul fichier et sur les contrôles définis ci-dessus.

## Tests automatisés de l'outil

Commande exécutée :

```powershell
python -m unittest discover -s tests/data_audit -v
```

Résultat observé : **17 tests exécutés, tous réussis (`OK`)**. Ils couvrent notamment :

- sélection HR avec des valeurs PULSE volontairement différentes ;
- lecture du fichier entier, conservation des octets et échantillons début/fin ;
- BOM UTF-8, espaces des en-têtes et noms ambigus ;
- valeurs absentes, non numériques et infinies, sans imputation ;
- doublons non consécutifs, désordre, trous et temps hors grille ;
- cadence décimale sans arrondi flottant ;
- lignes mal formées, absence de HR et fichiers vides ;
- correspondance du SHA-256, altération d'un fichier et manifeste ambigu ;
- génération cohérente JSON/Markdown, protection des fichiers sources et erreurs CLI.

Ces cas construits sont des tests techniques de l'audit. Ils ne sont pas des
résultats obtenus sur des patients, des tests d'import Java ou des évaluations ML.
Les autres composants n'ont pas été modifiés et leurs suites n'ont pas été relancées.

## Git et validation

- `git add` et `git commit` ont enregistré localement le socle 3.1 validé :
  **`99f4d87` — chore: valider le socle CardioView section 3.1**.
- `git switch -c codex/c3-05-audit-bidmc` a isolé cette tâche. Les nouveaux fichiers
  et modifications C3-05 restent à examiner, sans commit de cette tâche.
- `main` n'a pas été modifiée ; aucun push n'a été effectué.
- Aucun changement du rapport LaTeX, des entités JPA ou de l'interface bordeaux.

**C3-05 attend la validation de Yasmine.** La tâche suivante du guide est C3-06,
validation des CSV et bilan côté backend ; elle n'est pas commencée ici.
