# Audit final de CardioView

Audit du 11 décembre 2026 sur `main` au commit
`f9bf4869ade90410fb0cdfb10296a2e932aabf88`. Les références documentaires
sont le PDF local `rapport_cardioview.pdf`, exporté le 7 décembre, et le
guide `Guide_CardioView_Codex_Anomalies_Apres_C3-08B.md`. Le tableau 2.2
du rapport définit le périmètre fonctionnel. La colonne « Vérification »
repose sur le code actuel et les essais de cet audit.

## Couverture BF1 à BF12

| Besoin | État dans le prototype | Vérification |
| --- | --- | --- |
| BF1 Authentification | Terminé | Connexion valide, identifiants incorrects avec HTTP 401, déconnexion 204, session inutilisable après déconnexion. Expiration également couverte par les régressions serveur. |
| BF2 Autorisations | Terminé | Import disponible aux deux rôles. L’accès aux séances et exécutions d’un autre opérateur est refusé. Contrôles REST, CSRF, origine WebSocket, retrait de droits et fermeture des abonnements testés. |
| BF3 Import CSV | Terminé | Envoi réel depuis React. Un fichier BIDMC a été importé avec succès. Retour temporel bloquant refusé avec HTTP 422 et sans séance créée. Le réimport a inséré 0 mesure. |
| BF4 Bilan d’import | Terminé | React affiche le bilan serveur, les compteurs et causes de rejet. Le reçu historique reste identifiable. |
| BF5 Choix d’une séance | Terminé | Liste autorisée avec source, durée, nombre de mesures, filtres et pagination. Préparation d’une relecture depuis Séances. |
| BF6 Simulation | Terminé | Formulaire avec durée, cadence, scénario, BPM initial et graine. Deux scénarios artificiels ont confirmé la génération IoT et la persistance PostgreSQL. |
| BF7 Suivi | Terminé | Réception des trames `SUBSCRIBED`, `STATE` et `POINT`. Les points publiés pendant la navigation ont été récupérés sans doublon au retour sur Suivi. |
| BF8 Commandes | Terminé | Démarrage, pause, reprise, arrêt et conservation de la position à l’arrêt. Une deuxième relecture préparée de la même séance a conservé sa position initiale. |
| BF9 Historique | Terminé | Les bornes inclusives et la concordance entre la courbe et le tableau ont été vérifiées sur les deux sources. Le nombre de points manquants peut être indéterminable sur un CSV. |
| BF10 Analyse | Terminé dans le cadre expérimental | Appels réels à ARIMA et XGBoost depuis Suivi. Une prévision BPM et une tendance ont été obtenues à +10 s pour chacune des deux sources. Historique insuffisant explicite au départ. |
| BF11 Évaluation | Terminé pour le protocole hors ligne | Partitions par enregistrement avant fenêtrage. Métriques reproduites par recalcul depuis les prédictions archivées, résultats avec références et limites. La séparation par patient ne peut pas être garantie à partir des seules clés disponibles. |
| BF12 Alertes BPM | Terminé dans le cadre expérimental | `NON_EVALUABLE` avant le premier point, `NORMAL` sur la simulation stable et `ALERTE_POTENTIELLE` sur une simulation de démonstration dépassant le seuil haut. Les scénarios dédiés vérifient aussi seuil bas, variation et retour à la normale. |

Les tâches de flux et de concurrence C3-22 à C3-25 et C3-27 sont couvertes
par les deux canaux WebSocket et par les essais d’origine, droits, accès
simultanés, interruption, messages invalides et rattrapage. C3-26 est
couvert par Historique. C4-15 à C4-18 et C4-ANOM-01 à C4-ANOM-04 sont
livrées dans le périmètre décrit ci-dessus. Les suites C3-29 et C3-30,
les comparaisons C4-19 et C4-20 et les preuves C3-32, C4-21 et C5 sont
référencées dans ce bilan. Les limites de C4-22 sont documentées dans
les protocoles. Les éléments factuels de C4-23 sont réunis pour la
mise à jour du chapitre 4. L’actualisation des diagrammes (C3-28) et
l’intégration des preuves dans le rapport restent soumises à validation.

## Écarts entre le PDF et la version vérifiée

| Passage | État observé |
| --- | --- |
| Fig. 2.8, p. 13 | Maquette. La courbe de Suivi montre les mesures et les cartes affichent la sortie ARIMA et la classe XGBoost. La courbe de projection pointillée de la maquette n’est pas rendue par l’application. La progression réelle est affichée en position de lecture. |
| Fig. 2.9, p. 14 | Maquette. Les filtres réels utilisent les secondes. Une séance simulée exige aussi de choisir l’exécution. Le nombre de points manquants peut rester indéterminable pour un CSV dont la cadence attendue est inconnue. |
| Tableaux 3.3 et 3.4, pp. 20 et 22 | Le schéma a évolué jusqu’à V5. Configuration, exécution et résultats de modèles sont persistés. L’historique emploie `GET /seances/{id}/historique`, le rattrapage `GET /executions/{id}/mesures?afterPosition=…` et BF12 `GET /executions/{id}/surveillance`. La route d’historique des alertes envisagée est distincte de la surveillance actuelle par exécution. |
| Sections 4.6 à 4.8, pp. 27–29 | Le PDF décrit encore un protocole prévu et un squelette FastAPI. Les métriques existent et l’intégration Spring Boot, FastAPI et React a été exécutée. |
| Fig. 5.1 et §5.2, p. 31 | La capture d’un ancien reçu JSON est authentique pour C3-08. L’envoi réel par le bouton a ensuite été livré en C3-08B et revalidé dans Brave. |
| §5.3 et tableau 5.3, pp. 32 et 34 | Le report des essais d’abonnement et la liste des travaux techniques restants décrivent un état ancien. Les essais WebSocket ont été exécutés dans la régression Java et le parcours navigateur. |
| §5.4–5.5, pp. 32–33 | Les preuves V2 et les anciens totaux restent des jalons historiques. Pour la soutenance, citer séparément la régression présente et la preuve V1–V5. |

Le PDF et les fichiers Overleaf sont conservés tels quels.

## Régressions et défauts

| Suite fraîche | Réussis | Échecs |
| --- | ---: | ---: |
| Backend Spring Boot et PostgreSQL isolé | 341 | 0 |
| Simulateur IoT | 39 | 0 |
| Frontend Node, tests unitaires | 75 | 0 |
| Frontend Vitest et React | 93 | 0 |
| Python, API et protocoles hors ligne | 96 | 0 |
| **Total** | **644** | **0** |

Les 644 tests correspondent à la passe complète avant le correctif visuel.
Les 22 tests Historique et Importation ont réussi
deux fois de suite, en plus de la suite complète. Les passes répétées
ne sont pas ajoutées aux 644. Les anciens dépassements de délai concernaient
l’attente des options de séance et celle de la lecture du fichier CSV.
Ils ne se sont pas reproduits pendant l’audit. Le premier script Brave a
utilisé un sélecteur trop strict pour le choix de séance. Le parcours a été
repris sur la même base avec le sélecteur corrigé. Le nom accessible
« Séance » a ensuite été confirmé via le rôle de la liste déroulante.
Les graduations décimales de l’axe BPM dans Suivi pouvaient être tronquées.
Le correctif élargit l’axe et applique le format français déjà utilisé dans
Historique, avec un maximum de deux décimales. La série de mesures et les
résultats de calcul sont conservés. Après ce changement, le build Vite et
les 32 tests ciblés Suivi et Historique ont réussi. Les cinq graduations
ont été contrôlées dans Brave, sur ordinateur et à 390 px de largeur.

Les essais d’intégration ont utilisé une base PostgreSQL 18.7 isolée,
distincte des bases de développement et de démonstration. L’environnement
des tests utilisait Java 21.0.10, Node 20.19.6, Python 3.14.2 et Vite 8.4.0.

## Résultats hors ligne

Le jeu de référence est BIDMC 1.0.0 et la séparation utilisée est de
37 enregistrements d’entraînement, 8 de validation et 8 de test.
Les métriques ci-dessous ont été recalculées à partir des CSV de
prédictions locaux, sans réentraînement.

| Méthode | Effectif | Résultat |
| --- | ---: | --- |
| ARIMA(2,0,0), horizon de 10 s | 161 calculs aboutis sur 168 origines | MAE 1,262 BPM, RMSE 2,775 BPM |
| Persistance, mêmes origines | 161 | MAE 1,503 BPM, RMSE 3,494 BPM |
| XGBoost | 664 fenêtres | Accuracy 73,34 %, F1 macro 0,579 |
| Référence majoritaire | 664 fenêtres | Accuracy 76,20 %, F1 macro 0,288 |

Les comparaisons doivent rester séparées. La couverture ARIMA est de
95,8 % sur ce test, et les métriques appariées concernent les 161 calculs
aboutis. XGBoost améliore le F1 macro tout en ayant une accuracy inférieure
à la référence majoritaire. Ces résultats décrivent le protocole expérimental.
Ils ne qualifient pas les alertes BF12 sur des patients.

- [Résultats ARIMA](../analysis-service/training/results/arima-bidmc-1.0.0.json)
- [Résultats XGBoost et matrice](../analysis-service/training/results/xgboost-bidmc-1.0.0.json)
- [Protocole XGBoost et définition des classes](../analysis-service/training/README-XGBoost.md)

## Preuves et limites

L’audit a documenté dans Brave le contrôle d’accès, les imports acceptés et
refusés, le pilotage, le rattrapage, l’historique sur les deux sources et
l’analyse intégrée. Les relevés SQL en lecture seule confirment les
migrations V1 à V5 et leurs relations. Les captures, traces brutes et
relevés SQL sont conservés séparément pour la préparation du rapport.

Le prototype est prêt pour une démonstration locale. Les chapitres sur
l’architecture, les modèles et la réalisation restent à synchroniser
avec le code. Le modèle XGBoost doit être disponible sur le poste de
présentation. La surveillance s’actualise au plus une fois par seconde
et porte sur la dernière position évaluée. Aucun journal d’alertes ni
dispositif de notification n’est livré dans ce périmètre.
