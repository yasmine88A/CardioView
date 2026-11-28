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
