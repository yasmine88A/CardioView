# Service d'analyse CardioView · C4-15

Depuis la racine du dépôt sous PowerShell, avec CPython 3.14.2 utilisé pour les expériences :

```powershell
python -m venv analysis-service/.venv
$analysisPython = 'analysis-service/.venv/Scripts/python.exe'
& $analysisPython -m pip install -r analysis-service/requirements.txt
& $analysisPython -m uvicorn app.main:app --app-dir analysis-service --host 127.0.0.1 --port 8000
```

Ouvrir [Swagger](http://127.0.0.1:8000/docs) ou consulter
[`GET /health`](http://127.0.0.1:8000/health). La santé indique séparément
la disponibilité des deux méthodes. Le service est destiné à la boucle locale
et ne requiert aucune connexion PostgreSQL.

## Prédictions

| Route | Calcul |
| --- | --- |
| `POST /predict/arima` | Ajuste ARIMA(2,0,0) sur 60 mesures et renvoie la prévision du BPM à +10 s. |
| `POST /predict/xgboost` | Applique le classifieur existant sur les caractéristiques causales des mêmes 60 mesures et renvoie `BAISSE`, `STABLE` ou `HAUSSE` à +10 s. |

Les deux routes reçoivent le même JSON :

- `forecast_at` est l'instant de prévision, en secondes écoulées entières.
- `measurements` contient au plus 60 objets `{elapsed_seconds, bpm}`, ordonnés
  par temps strictement croissant, dans l'intervalle inclusif
  `[forecast_at - 59, forecast_at]`. Un BPM renseigné doit être numérique,
  fini, strictement positif et inférieur ou égal à la plus grande valeur float32. Toute mesure
  postérieure à `forecast_at` entraîne un rejet.
- Une seconde absente ou un BPM `null` représente une lacune. Les extrémités
  doivent être mesurées. Une lacune interne d'au plus deux secondes consécutives est
  comblée par la dernière mesure connue. Le nombre de valeurs ainsi comblées est
  renvoyé dans `imputed_samples`. Une série à une autre cadence doit être préparée
  sur la grille à 1 Hz avant d'appeler le service.
- `horizon_seconds` est facultatif et vaut 10. Les autres horizons sont refusés.

Exemple reproductible avec une série contrôlée, à exécuter dans un autre terminal :

```powershell
$measurements = 0..59 | ForEach-Object {
    @{ elapsed_seconds = $_; bpm = [math]::Round(72 + 2 * [math]::Sin($_ * 0.45) + [math]::Cos($_ * 1.37), 3) }
}
$body = @{ forecast_at = 59; horizon_seconds = 10; measurements = @($measurements) } |
    ConvertTo-Json -Depth 4
foreach ($model in 'arima', 'xgboost') {
    Invoke-RestMethod -Method Post -Uri "http://127.0.0.1:8000/predict/$model" `
        -ContentType 'application/json' -Body $body
}
```

| HTTP | Statut JSON | Signification |
| --- | --- | --- |
| 200 | `OK` | Valeur `bpm` pour ARIMA ou classe `trend` pour XGBoost. |
| 200 | `INSUFFICIENT_DATA` | Historique incomplet, lacune trop longue ou historique constant pour ARIMA. |
| 422 | `INVALID_REQUEST` | Format, paramètres ou instants invalides. Les erreurs structurées ne renvoient pas les mesures soumises. |
| 503 | `MODEL_UNAVAILABLE` | Fichiers XGBoost absents, illisibles, corrompus ou incompatibles. |
| 500 | `CALCULATION_ERROR` | Échec de calcul, par exemple un ajustement ARIMA sans convergence. |

Les réponses de prédiction identifient le modèle, la version du protocole,
l'origine, l'horizon et le motif éventuel. Les résultats portent
`experimental: true`. Les seuils de labellisation XGBoost de ±2 BPM et
l'horizon de 10 s restent à valider avec l'encadrante. Les résultats ne
constituent pas un diagnostic médical.

## Modèle XGBoost local

Le service charge au démarrage `model.ubj` et `model-parameters.json` depuis
`models/xgboost/bidmc-1.0.0/` à la racine du dépôt. Il vérifie leur cohérence
avec le résultat expérimental versionné, notamment l'empreinte SHA-256,
l'ordre des caractéristiques, l'encodage des classes et l'objectif du
classifieur. Le service utilise directement l'artefact natif approuvé.
Sur un autre poste, suivre les [instructions de reconstruction](training/README-XGBoost.md#reproduction-sous-windows)
pour mettre en place les deux fichiers. ARIMA reste disponible si le modèle XGBoost est absent.

## Intégration avec CardioView · C4-16 à C4-18

Dans **Suivi**, le bouton **Lancer l’analyse** appelle
`POST /api/executions/{id}/analyses` avec la session et le jeton CSRF de
l'opérateur. Le backend contrôle son rôle et la propriété de la séance et
de l'exécution. Il sélectionne les dernières mesures jusqu'à la position
persistée de cette exécution. Pour une relecture, les mesures CSV originales
sont bornées par la position rejouée. Pour une simulation, les mesures viennent
uniquement de l'exécution choisie. Aucune valeur postérieure ne part vers FastAPI.

Configurer `ANALYSIS_BASE_URL` sur un port HTTP de la boucle locale
(par défaut `http://localhost:8000`). Spring effectue deux appels avec des
délais de connexion et de lecture distincts. Les requêtes FastAPI contiennent
seulement les temps écoulés, les BPM et l'horizon. Elles n'incluent aucun
identifiant d'utilisateur ou de séance. Un calcul manuel en cours bloque le
second clic. La progression et les événements WebSocket ne déclenchent aucun
calcul automatique.

Le retour Spring identifie l'exécution, la séance, la source, la position,
l'origine en secondes, l'horizon et les résultats `arima` et `xgboost`. Le
code HTTP 200 contient les statuts propres aux modèles, y compris un échec
partiel ou une panne FastAPI. Les erreurs de session et de droits restent des
401 ou 403. Une fenêtre à cadence fractionnaire est signalée sans arrondir les
instants. La réponse indique l'origine utilisée même si l'exécution avance
pendant le calcul.

Pour une origine exploitable, les deux statuts sont enregistrés ensemble dans
`resultat_modele` (migration V4). `instant_reference` représente le repère
logique UTC de l'exécution (date de début + temps écoulé), y compris après une
pause. En l'absence d'origine exploitable, l'API signale l'insuffisance des données
et aucune ligne n'est créée. Les cartes se recalculent sur demande après
rechargement de la page.

## Tests

```powershell
$analysisPython = 'analysis-service/.venv/Scripts/python.exe'
& $analysisPython -m pip install -r analysis-service/requirements-dev.lock
& $analysisPython -m pytest -q analysis-service/tests
```

Le test de comparaison avec le classifieur réel requiert les deux fichiers locaux.
Les tests des protocoles hors ligne utilisent également leurs dépendances
d'entraînement, notamment Matplotlib pour ARIMA.
