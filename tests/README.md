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
