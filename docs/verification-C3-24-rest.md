# C3-24 — Pilotage React, volet REST

Le guide C3-24 prévoit le client REST/WebSocket, l’affichage des BPM et les commandes. Ce changement livre le volet disponible avec les API C3-11 et C3-12. Il reprend la disposition de la figure 2.8 du rapport PFA pour la source, les indicateurs et la barre de commandes.

## Parcours opérateur

Après avoir préparé une relecture depuis **Séances** ou une simulation depuis **Nouvelle simulation**, cliquer sur **Ouvrir le pilotage**. Le menu **Suivi** permet également d’ouvrir une exécution connue par son numéro. L’URL `/suivi/{id}` peut être ouverte directement. Une connexion est requise et l’API vérifie le rôle et la propriété à chaque appel. Le backend ne propose actuellement aucune route de liste des exécutions.

| État reçu | Commandes actives |
| --- | --- |
| `PREPARED` | Démarrer |
| `RUNNING` | Pause, Arrêter |
| `PAUSED` | Reprendre, Arrêter |
| `STOPPED`, `FINISHED` | Aucune |

La page affiche l’état et la position enregistrés côté serveur. Pour une relecture, elle affiche la dernière fréquence et son temps d’origine dès que l’API fournit le point. L’index de mesure et le numéro de ligne CSV restent visibles. Le backend n’expose pas de BPM simulé dans cette réponse.

La lecture se fait sur `GET /executions/{id}`. Les quatre POST passent par le client HTTP commun, avec le cookie de session et un jeton CSRF frais pour chaque action. Après une commande, une lecture confirme l’état et récupère le dernier point. Une réponse lente, une erreur réseau ou un conflit ne pointent jamais vers une nouvelle soumission automatique du POST. Tant qu’une lecture a échoué, les commandes restent indisponibles et le dernier état confirmé peut être consulté jusqu’à une nouvelle actualisation.

L’actualisation automatique utilise seulement REST. Elle a lieu toutes les secondes pendant `RUNNING`, dans un onglet visible, pendant au plus une minute après ouverture, commande ou actualisation manuelle. Le bouton **Actualiser** relance l’observation. La fenêtre bornée évite qu’une page laissée ouverte prolonge indéfiniment la session. La cadence de lecture du serveur peut dépasser celle de l’écran, qui montre le dernier point disponible au moment du GET.

## Vérification

Depuis `CardioView-travail` :

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

**135 tests frontend réussis** (71 tests Node et 64 tests React) et build Vite réussi. Les 13 nouveaux parcours vérifient l’accès aux exécutions, l’enchaînement des commandes, les en-têtes CSRF, les conflits, les coupures, l’expiration de session, l’actualisation et l’annulation d’une lecture devenue obsolète.

Le parcours Chrome a utilisé un PostgreSQL jetable sur `55438`, Spring Boot sur `18092` et le build React sur `5187`. L’opérateur a préparé la relecture d’un CSV de test, puis a démarré, mis en pause, repris et arrêté l’exécution. La page a affiché le point d’origine à 72,125 BPM et a retrouvé l’état arrêté après rechargement. Une simulation préparée depuis le formulaire a atteint sa fin naturelle. Les cinq commandes réelles portaient un jeton CSRF. L’accès du Responsable des données a été refusé dans l’interface et par l’API (HTTP 403). Les captures ordinateur et mobile sont conservées dans `tmp/c3-24`. Le test n’a ouvert aucune connexion WebSocket et le conteneur de test a été retiré.

## Fichiers

- `frontend/src/pages/ExecutionPage.jsx`, `frontend/src/lib/executionApi.js` et `frontend/src/lib/useExecution.js` servent l’écran, les requêtes et le suivi de l’état.
- `frontend/src/App.jsx`, `frontend/src/auth/session.js`, `frontend/src/components/AuthenticatedLayout.jsx` et `frontend/src/components/PreparationResult.jsx` relient les préparations et la navigation à l’écran protégé.
- `frontend/src/styles/executions.css` et `frontend/src/main.jsx` ajoutent le style de l’écran en reprenant la palette existante.
- `frontend/spec/executions.test.jsx` ajoute les tests de pilotage. `frontend/spec/seances.test.jsx`, `frontend/spec/authentication.test.jsx` et `frontend/test/auth-session.test.js` vérifient la navigation et les permissions.
