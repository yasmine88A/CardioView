# Prévisions BPM hors ligne sur BIDMC

Cette phase couvre C4-01 à C4-09, le bilan des partitions C4-19 et la partie ARIMA des résultats et limites C4-20/C4-22. Elle produit des prévisions numériques expérimentales. L’intégration au service FastAPI et aux écrans est prévue après validation du protocole.

## Données et préparation

Le corpus est le **BIDMC PPG and Respiration Dataset**, version 1.0.0, de Marco Pimentel, Alistair Johnson, Peter Charlton et David Clifton. Les 53 fichiers `bidmc_XX_Numerics.csv` sont vérifiés contre le manifeste SHA-256 officiel. La licence Open Data Commons Attribution v1.0 accompagne la source. [PhysioNet — jeu de référence](https://physionet.org/content/bidmc/1.0.0/) · [Pimentel et al. — publication d’origine](https://doi.org/10.1109/TBME.2016.2613124)

Seuls `Time [s]` et `HR` sont utilisés. Les temps doivent être des secondes entières non négatives et les BPM des nombres finis strictement positifs. Les temps invalides et les BPM manquants ou invalides sont comptés et écartés de la série exploitable. Si un instant apparaît plusieurs fois, toutes ses valeurs sont exclues. Les instants décroissants et les secondes absentes sont recensés et les observations conservées sont ordonnées par temps. Le CSV source reste intact.

L’audit a compté **25 493 lignes**, **25 488 HR exploitables**, **4 HR manquantes** et **1 temps invalide**. Il a relevé zéro BPM invalide, zéro doublon temporel, zéro temps décroissant et zéro seconde absente entre les temps valides. Les durées observées sont de 479 ou 480 s et les fichiers contiennent de 477 à 481 HR exploitables. BIDMC 01 conserve 481 HR, entre 0 et 480 s. L’inventaire détaillé, les bornes temporelles et les empreintes figurent dans le [résumé JSON](results/arima-bidmc-1.0.0.json).

## Protocole

- Séparation par identifiant d’enregistrement avant le fenêtrage. La graine **42** donne **37 entraînement / 8 validation / 8 test** (69,8 % / 15,1 % / 15,1 %). Les listes sont dans le JSON. Les CSV numériques ne fournissent pas de clé indépendante permettant de vérifier un regroupement par patient.
- Cadence de référence **1 Hz** et horizon exploratoire **+10 s**. Les prévisions concernent la HR observée à `t + 10`. Les origines commencent 59 s après le premier temps et sont espacées de 20 s. L’historique inclut seulement les instants jusqu’à `t` et ses deux bornes doivent être observées.
- Un trou interne d’au plus deux secondes est comblé avec la dernière observation antérieure de la fenêtre. Une lacune plus longue invalide la fenêtre. Une cible absente exclut l’origine. Les imputations sont comptées et aucune valeur future ne sert à préparer les entrées. Le modèle travaille directement en BPM.
- L’ensemble d’entraînement sert au diagnostic de stationnarité ADF sur le plus long segment observé et contigu de chaque fichier. Dans cet essai, 30 diagnostics sur 37 rejettent l’hypothèse de racine unitaire au seuil de 5 %. Ce diagnostic décrit le corpus de développement. ARIMA est réajusté sur l’historique passé de **chaque** origine, avec contraintes de stationnarité et d’inversibilité, et au plus 100 itérations.
- Cinq ordres ARIMA, `(1,0,0)`, `(2,0,0)`, `(1,1,0)`, `(0,1,1)` et `(1,1,1)`, sont comparés avec 30 ou 60 échantillons d’historique sur les mêmes 168 origines de validation. La sélection minimise la MAE avec repli explicite sur la persistance en cas d’échec. Les départages privilégient la couverture ARIMA, puis la simplicité de l’ordre et la fenêtre la plus courte. Le test est évalué après sélection.
- Pour une série trop courte, constante, invalide ou un ajustement défaillant, l’estimateur renvoie un statut sans valeur ARIMA. La référence « persistance » est le dernier BPM observé à l’origine. Les scores ARIMA seuls sont calculés sur les prévisions abouties et comparés à la persistance sur exactement les mêmes origines. Les scores de repli sont calculés séparément. [API ARIMA de statsmodels](https://www.statsmodels.org/stable/generated/statsmodels.tsa.arima.model.ARIMA.html)

## Résultats mesurés

La validation a retenu **ARIMA(2,0,0)** avec **60 échantillons**, pour une MAE avec repli de **1,349874 BPM** sur 168 origines. Dans cette configuration, 161 ajustements de validation ont produit une valeur, six historiques étaient constants et un ajustement n’a pas convergé.

| Méthode sur le test | Origines | MAE (BPM) | RMSE (BPM) |
| --- | ---: | ---: | ---: |
| ARIMA | 161 | 1,262018 | 2,774834 |
| Persistance sur les mêmes origines | 161 | 1,503106 | 3,494450 |
| ARIMA avec repli sur la persistance | 168 | 1,215386 | 2,717505 |
| Persistance sur toutes les origines | 168 | 1,446429 | 3,421744 |

Les huit enregistrements de test ont fourni 168 cibles observées. Sept historiques constants n’ont pas produit de prévision ARIMA, soit une couverture de **95,8 %**. Aucune fenêtre du test n’a utilisé d’imputation. ARIMA réduit les deux erreurs agrégées sur cet essai apparié. Sa MAE dépasse cependant celle de la persistance sur deux des huit enregistrements.

## Reproduction sous Windows

Depuis la racine du dépôt avec CPython **3.14.2** x64, lancer dans PowerShell :

```powershell
python -m venv tmp/c4-arima/.venv
$python = "./tmp/c4-arima/.venv/Scripts/python.exe"
& $python -m pip install -r analysis-service/training/requirements-arima.lock -r analysis-service/requirements-dev.lock
$env:PYTHONPATH = "analysis-service"
$env:PYTHONDONTWRITEBYTECODE = "1"
$env:OPENBLAS_NUM_THREADS = "1"
$env:OMP_NUM_THREADS = "1"
$env:MPLBACKEND = "Agg"
$env:MPLCONFIGDIR = "tmp/c4-arima/matplotlib"

& $python -m training.bidmc
& $python -m training.evaluate_arima --output tmp/c4-arima/reference
& $python -m pytest -p no:cacheprovider analysis-service/tests analysis-service/training/tests
```

Le premier module télécharge ou vérifie les données publiques dans `data/physionet/bidmc/1.0.0`. Le module d’évaluation lit ces fichiers localement. Il écrit `summary.json` (versions, empreintes et métriques), `predictions.csv` (détail des 168 origines) et `predictions.png` (courbe de BIDMC 02, premier enregistrement de test disposant de prévisions ARIMA par ordre d’identifiant). Les données brutes et sorties détaillées restent sous les chemins ignorés par Git. Le résumé de référence est conservé avec les scripts.

Deux exécutions dans cet environnement ont produit des fichiers JSON, CSV et PNG identiques octet pour octet. Le CSV a aussi été comparé aux mesures sources aux 168 instants d’origine et de cible, et les métriques ARIMA ont été recalculées à partir du CSV. **26 tests ont réussi**, dont 24 sur la chaîne ARIMA et deux régressions FastAPI. Pytest a relevé 23 avertissements de dépréciation dans les dépendances.

## Limites

BIDMC regroupe de courts extraits de soins intensifs. Les origines d’un même enregistrement restent corrélées, la taille du test est limitée et la fréquence de réajustement n’a pas été évaluée en service. L’horizon à 10 s est un paramètre expérimental à valider avec l’encadrante. Les chiffres décrivent cet essai et ne constituent pas une validation clinique ni une mesure de généralisation à d’autres populations.
