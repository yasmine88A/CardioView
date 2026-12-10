# Classification expérimentale des tendances HR avec XGBoost

Cette étude couvre C4-10 à C4-14. Elle applique le protocole du chapitre 4 au jeu de référence [PhysioNet BIDMC 1.0.0](https://physionet.org/content/bidmc/1.0.0/), en repartant des partitions du [résumé ARIMA](results/arima-bidmc-1.0.0.json). Le fichier de résultats XGBoost contient les identifiants publics des enregistrements, les empreintes et la configuration de l’expérience. [Résultats de référence](results/xgboost-bidmc-1.0.0.json)

## Données et cible

Les 53 fichiers publics `Numerics.csv` sont vérifiés par SHA-256. L’étude utilise exclusivement `Time [s]` et `HR`. Les partitions proviennent du résultat ARIMA, avec la graine originale 42. Leur disjonction et la concordance du manifeste sont vérifiées avant de construire les fenêtres.

| Partition | Enregistrements | Exemples | BAISSE | STABLE | HAUSSE |
| --- | ---: | ---: | ---: | ---: | ---: |
| Entraînement | 37 | 3 057 | 459 | 2 154 | 444 |
| Validation | 8 | 664 | 87 | 480 | 97 |
| Test | 8 | 664 | 79 | 506 | 79 |
| Total | 53 | 4 385 | 625 | 3 140 | 620 |

Chaque exemple utilise 60 valeurs à 1 Hz, de `t−59` à `t`, avec une origine tous les 5 s. Les 12 caractéristiques sont HR à `t` et aux retards 1, 2, 5, 10, 20 et 40 s, la moyenne, l’écart-type de population, la variation sur la fenêtre, la variation sur 5 s et la pente linéaire en BPM/s. Les entrées restent en BPM ou BPM/s selon la caractéristique. Aucun ajustement de normalisation n’est nécessaire.

Le fenêtrage causal commun avec ARIMA autorise un maintien de la dernière observation sur deux secondes internes au maximum. Les bornes de l’historique et la cible doivent correspondre à des observations effectives. Dans l’étude de référence, 14 origines d’entraînement sont exclues, dont 13 pour l’historique et une pour une cible absente. Aucune fenêtre retenue n’a utilisé d’imputation.

L’étiquette est calculée à partir de `ΔHR = HR(t+10 s) − HR(t)`, avec les règles suivantes.

| Classe | Code | Règle de l’essai |
| --- | ---: | --- |
| BAISSE | 0 | ΔHR ≤ −2 BPM |
| STABLE | 1 | −2 BPM < ΔHR < +2 BPM |
| HAUSSE | 2 | ΔHR ≥ +2 BPM |

L’horizon de 10 s et les deux seuils sont **expérimentaux et à valider avec l’encadrante**. Les critères sont configurables avec `--horizon`, `--fall-threshold` et `--rise-threshold`. La mesure future sert à construire l’étiquette. Les caractéristiques sont calculées dans une fonction qui reçoit uniquement les 60 échantillons passés.

## Entraînement et sélection

Huit configurations combinent les profondeurs 2 et 4, les 80 et 160 itérations et l’activation ou non de la pondération par fréquence inverse. Les poids utilisent uniquement les fréquences d’entraînement, selon `n / (3 × effectif de la classe)`. La sélection maximise le F1 macro de validation. En cas d’égalité, elle privilégie l’accuracy, puis la profondeur et le nombre d’itérations les plus faibles, puis la configuration sans pondération.

Le modèle retenu est un `XGBClassifier` pondéré de **profondeur 4**, avec **160 itérations**, un taux d’apprentissage de **0,05**, `min_child_weight=5` et `reg_lambda=1`. L’objectif est `multi:softprob`, avec arbres histogrammes, graine 42 et un seul thread CPU. Le F1 macro de validation est de **0,555110**. Le modèle livré est celui entraîné sur les 37 enregistrements d’entraînement. L’ensemble de test est fenêtré et évalué après le choix du modèle et de la référence. La référence prédit **STABLE**, la classe majoritaire en entraînement.

## Mesures sur les huit enregistrements de test

| Méthode | Exemples corrects | Accuracy | F1 macro |
| --- | ---: | ---: | ---: |
| XGBoost | 487 / 664 | 73,343 % | 0,578996 |
| Classe majoritaire | 506 / 664 | 76,205 % | 0,288319 |

| Classe | Effectif réel | Précision XGBoost | Rappel XGBoost | Précision référence | Rappel référence |
| --- | ---: | ---: | ---: | ---: |
| BAISSE | 79 | 39,84 % | 62,03 % | 0 % | 0 % |
| STABLE | 506 | 89,96 % | 79,64 % | 76,20 % | 100 % |
| HAUSSE | 79 | 37,63 % | 44,30 % | 0 % | 0 % |

Matrice de confusion XGBoost. Les lignes sont les classes réelles et les colonnes les classes prédites.

| Réelle ↓ / Prédite → | BAISSE | STABLE | HAUSSE |
| --- | ---: | ---: | ---: |
| BAISSE | 49 | 20 | 10 |
| STABLE | 55 | 403 | 48 |
| HAUSSE | 19 | 25 | 35 |

La référence prédit STABLE dans les 664 cas. Sa colonne STABLE contient respectivement 79, 506 et 79 exemples et ses autres colonnes sont nulles. La précision est comptée à zéro lorsque la méthode ne prédit aucun exemple de la classe.

Avec 76,2 % de STABLE dans le test, l’accuracy favorise la référence majoritaire. XGBoost retrouve 49 baisses et 35 hausses, au prix de 103 fenêtres réellement stables prédites en baisse ou en hausse. Ce compromis explique la hausse du F1 macro et la baisse de l’accuracy.

## Reproduction sous Windows

Depuis la racine du dépôt, avec CPython 3.14.2 x64 et les fichiers BIDMC déjà présents dans `data/physionet/bidmc/1.0.0`.

```powershell
python -m venv tmp/c4-xgboost/.venv
$xgPython = "./tmp/c4-xgboost/.venv/Scripts/python.exe"
& $xgPython -m pip install -r analysis-service/training/requirements-xgboost.lock -r analysis-service/requirements-dev.lock -r analysis-service/training/requirements-arima.lock
$env:PYTHONPATH = "analysis-service"
$env:PYTHONDONTWRITEBYTECODE = "1"
$env:OMP_NUM_THREADS = "1"
$env:OPENBLAS_NUM_THREADS = "1"

& $xgPython -m training.evaluate_xgboost --output tmp/c4-xgboost/reference
& $xgPython -m training.evaluate_xgboost --output tmp/c4-xgboost/reproduction
& $xgPython -m pytest -p no:cacheprovider analysis-service/tests analysis-service/training/tests
```

Si les fichiers BIDMC manquent, `& $xgPython -m training.bidmc` les télécharge et les vérifie. Le verrou ARIMA de la commande d’installation permet de relancer ses tests avec les régressions FastAPI. Les dépendances propres au modèle XGBoost sont dans son verrou dédié.

Les sorties comprennent `model.ubj` au format natif XGBoost, `model-parameters.json` avec l’ordre des caractéristiques et l’encodage, `predictions.csv` et `summary.json`. Les deux exécutions de référence ont produit ces quatre fichiers identiques octet pour octet. Le modèle rechargé a reproduit les probabilités de test à l’identique. Les 664 étiquettes et les deux rapports ont aussi été contrôlés à partir du CSV de prédictions et des HR originales. **45 tests automatisés ont réussi**, dont 19 pour XGBoost, 24 pour ARIMA et 2 pour FastAPI. [Format de sérialisation XGBoost](https://xgboost.readthedocs.io/en/stable/tutorials/saving_model.html)

Une copie durable du modèle et de ses paramètres est conservée dans `models/xgboost/bidmc-1.0.0/` (ignoré par Git). Le résumé de référence contient l'empreinte SHA-256 du modèle. Pour reconstruire cette copie sur un autre poste, relancer la commande d'évaluation dans `tmp/c4-xgboost/reference`, comparer l'empreinte ci-dessous, puis copier `model.ubj` et `model-parameters.json` dans le dossier durable. Les prédictions détaillées restent locales sous `tmp/c4-xgboost`.

```powershell
$expected = (Get-Content -Raw analysis-service/training/results/xgboost-bidmc-1.0.0.json | ConvertFrom-Json).model.model_sha256
$generated = (Get-FileHash -Algorithm SHA256 tmp/c4-xgboost/reference/model.ubj).Hash.ToLowerInvariant()
$generated -eq $expected
```

Le résumé de référence est conservé avec le code. Les fichiers et résultats ARIMA d’origine sont conservés.

## Limites

Le jeu de test contient huit enregistrements courts d’un corpus de soins intensifs. Les fenêtres proches d’un même enregistrement se chevauchent et leurs résultats sont corrélés. La séparation est vérifiée par enregistrement. Les CSV numériques ne permettent pas de vérifier indépendamment une séparation par patient. Les classes minoritaires gardent une précision inférieure à 40 % dans cet essai. Les seuils décrivent une variation mathématique de HR, sans validation clinique. L’horizon et les seuils doivent être confirmés avant l’évaluation destinée au rapport définitif.
