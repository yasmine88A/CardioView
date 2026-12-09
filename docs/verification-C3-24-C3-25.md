# C3-24 et C3-25 — Suivi React et rattrapage

La page `/suivi/{id}` utilise le WebSocket de même origine. Elle attend
`SUBSCRIBED` pour cette exécution et le premier chargement des mesures avant
d'activer Démarrer. Les commandes passent toujours par REST avec CSRF.

Après une perte de connexion, le navigateur se réabonne avec un délai
progressif. Il récupère le préfixe manquant par
`GET /executions/{id}/mesures?afterPosition=0&limit=250`. Le numéro de position
est la place du point dans l'exécution, à partir de 1. Il est indépendant de
l'indice d'origine du fichier CSV. Le curseur `nextPosition` donne la fin de
la tranche parcourue. Les réponses REST et les points arrivés pendant la
lecture sont fusionnés par position. Un rechargement reprend à zéro.
La lecture est bornée au curseur confirmé en PostgreSQL et protégée par
les mêmes contrôles de rôle et de propriété que la lecture d'une exécution.

Le serveur diffuse les changements d'état après leur commit, y compris
une fin qui survient entre deux mesures. La page confirme ces transitions
par REST. Une coupure réseau et une fin d'exécution ont des statuts distincts.
Si une ancienne exécution simulée possède un curseur issu d'une version
antérieure à la persistance des BPM, ses positions sans valeur sont signalées
et le graphique laisse des ruptures dans la courbe.

`./scripts/Test-SqlVerification.ps1 -IncludeIotSmoke` lance les tests sur un
PostgreSQL jetable et un essai des deux services Spring Boot. Les tests React
utilisent le WebSocket simulé de Vitest pour vérifier les délais, les doublons
et le rattrapage pendant une coupure.
