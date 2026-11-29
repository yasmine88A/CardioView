# C3-16 — Interface React d'authentification

Livraison du **29 novembre 2026**, sur `codex/c3-16-authentification-react`, en
attente de validation. Lors de la reprise après interruption, la branche était
propre : C3-15 validée était déjà conservée dans le commit local `fdb88c6` et
la programmation de la couche React n'avait pas commencé. Le formulaire C3-08,
ses tests et le backend C3-15 ont été conservés et réutilisés.

Adresse de connexion : **<http://127.0.0.1:5173/connexion>**.
PostgreSQL, le JAR backend C3-15 et Vite ont été relancés après l'interruption et
restent disponibles. Aucun code backend, migration, rôle ou mot de passe n'a été
modifié. Aucun écran métier suivant, C3-17, push GitHub ou changement LaTeX.

## Code créé et modifié

| Fichier sous `frontend/` | Responsabilité |
| --- | --- |
| `src/pages/LoginPage.jsx` | Formulaire identifiant/mot de passe, labels accessibles, saisie masquée, chargement, messages et effacement du champ mot de passe après tentative. |
| `src/lib/httpClient.js`, `src/lib/api.js` | Client HTTP de même origine, cookies inclus, cache désactivé, erreurs contrôlées, jeton CSRF frais avant chaque POST. Aucun rejeu automatique d'une écriture refusée. |
| `src/auth/session.js` | État de session en mémoire : restauration, connexion, déconnexion, expiration, erreurs et règles de rôle. Protection contre les réponses asynchrones anciennes ; profil contrôlé, champs sensibles exclus. |
| `src/auth/AuthProvider.jsx` | Intégration React par `useSyncExternalStore`, vérification au chargement, au retour sur l'onglet et après restauration depuis le cache navigateur. Signal inter-onglets sans identifiant ni secret. |
| `src/auth/RequireSession.jsx` | Vérification avant d'ouvrir une nouvelle page protégée, redirection vers connexion, accès refusé et blocage en cas de déconnexion non confirmée. |
| `src/components/AuthenticatedLayout.jsx`, `Brand.jsx` | En-tête partagé, nom et rôles réels du compte, déconnexion, navigation. Un changement d'identité remonte le contenu pour retirer l'état du précédent utilisateur. |
| `src/styles/auth.css` | Carte de connexion bordeaux, rose clair, champs, messages, affichage des rôles et adaptation aux écrans étroits. |
| `src/App.jsx`, `src/main.jsx` | Routage public/protégé et fournisseur de session. `/` mène à l'importation après authentification ; l'ancien écran de préparation reste sous `/preparation`. |
| `src/pages/ImportPage.jsx` | Texte actualisé : la session est maintenant authentifiée ; le raccordement du bouton d'envoi demeure hors de C3-16. Le lecteur CSV et les bilans existants sont conservés. |
| `test/auth-session.test.js` | 21 nouveaux tests du client HTTP, des rôles, messages et courses entre requêtes. |
| `spec/authentication.test.jsx`, `vitest.config.js` | 15 tests React avec DOM de test : formulaire, redirections, rôles, erreurs, restauration et déconnexion. |
| `package.json`, `package-lock.json` | Scripts de tests et dépendances de développement verrouillées : Vitest 4.1.12, jsdom 27.4.0, Testing Library React 16.3.3 et DOM 10.4.2, compatibles avec Node 20.19.6 existant. |

Le guide demande connexion, gestion de session et états d'erreur pour C3-16.
La carte reprend identifiant, mot de passe, bouton bordeaux et zone de message
de la maquette 2.8.1. Le PDF initialement nommé `Rapport_PFA_...Corrige.pdf` n'étant
plus présent dans Downloads, la même maquette a été inspectée dans la version
locale `PFA_CardioView_Overleaf_Diagramme_Classes_Corrige.pdf`, page PDF 17.

## Session, cookies et CSRF

Le navigateur transmet le cookie HttpOnly émis par Spring ; React ne lit pas sa
valeur. La restauration utilise `GET /auth/me`. La connexion envoie `login` et
`password` en formulaire URL-encodé vers `POST /auth/login`. La déconnexion
utilise `POST /auth/logout`. Ces chemins passent par le proxy `/api` existant.

Avant chaque POST, le client demande `GET /auth/csrf` et transmet le jeton masqué
dans `X-CSRF-TOKEN`. Le jeton ne persiste pas entre opérations. Cela respecte sa
rotation après connexion, échec de connexion et déconnexion côté C3-15.
Spring Security et CSRF n'ont pas été désactivés ou modifiés.

Le profil est en mémoire, sans localStorage/sessionStorage. Aucun mot de passe,
cookie ou jeton CSRF n'est conservé dans le gestionnaire de session. Le mot de
passe reste temporairement dans le champ et la requête nécessaires à la connexion,
puis est effacé du formulaire. Les destinations de retour sont limitées aux pages
locales réalisées pour éviter une redirection externe.

Les deux rôles accèdent à `/importation` et `/preparation`. La navigation vers les
groupes de fonctions de suivi est refusée au responsable selon la matrice C3-15 ;
aucun de ces futurs écrans n'est développé. Les gardes React organisent la navigation ;
les autorisations de données restent contrôlées par le backend.

Un 401 après une session valide retire le profil et affiche « Votre session a expiré
ou a été fermée. Reconnectez-vous. ». Les mauvais identifiants, refus de sécurité,
réponses inattendues et pannes réseau ont des messages distincts. Une déconnexion
dont la réponse n'est pas confirmée masque l'espace et propose de réessayer.

Il n'y a pas de heartbeat périodique qui prolongerait indéfiniment une session
inactive. Une vérification est prévue après le délai contractuel de 30 minutes,
avec une marge de 5 secondes ; les réponses du serveur restent décisives.
Les changements confirmés de session avertissent les autres onglets par
BroadcastChannel. Si ce mécanisme manque, navigation et retour au premier plan
permettent toujours la vérification. Les réponses anciennes ne peuvent pas
restaurer un profil après déconnexion ou changement d'identité.

## Tests réellement exécutés

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

**74 tests réussis, 0 échec, 0 ignoré** :

- **59 tests Node** : les 38 tests CSV/bilans C3-08 conservés et 21 tests d'authentification.
- **15 tests React** : formulaire, erreurs 401/403/réseau, accès des deux rôles,
  restauration, déconnexion, session invalidée, refus de rôle et retour depuis le cache.

Les profils et secrets des tests automatisés sont construits pour ces tests ;
ils ne sont pas les mots de passe de démonstration. Les réponses HTTP des tests
React sont simulées dans le DOM de test, puis complétées par la vérification réelle
du navigateur ci-dessous.

Sortie complète : [tests frontend](security/c3-16-frontend-tests.txt).
Comptages extraits de cette sortie : [résultats JSON](security/c3-16-test-results.json).
Compilation Vite réussie : 39 modules, JavaScript environ 310 Ko / 99 Ko gzip.
L'installation npm a signalé **0 vulnérabilité**. Le backend étant inchangé,
ses 85 tests validés en C3-15 n'ont pas été relancés ni comptés comme nouveaux tests.

## Vérification dans le vrai navigateur

Utilisation du navigateur intégré sur le vrai Vite et le vrai Spring Boot,
avec les comptes C3-15 existants, sans interception ni réponse API fabriquée :

| Manipulation | Observation |
| --- | --- |
| Ouvrir connexion sans session | Formulaire bordeaux, aucun profil prérempli |
| Mauvais mot de passe pour `demo-responsable` | Message « Identifiant ou mot de passe incorrect. », champ mot de passe vidé |
| Connexion correcte du responsable | Importation accessible et rôle Responsable des données affiché |
| Recharger la page protégée | Session restaurée depuis Spring sans nouvelle saisie de mot de passe |
| Choisir le vrai CSV BIDMC 01 | Aperçu réel, 481 lignes détectées, HR initiales 94, 94, 94, 92, 93 ; aucun envoi |
| Responsable ouvrant `/suivi` | Message « Accès refusé » de la garde React ; aucune fonction de suivi développée |
| Déconnexion puis accès direct à `/importation` | Retour à connexion, aucun contenu privé affiché |
| Connexion de `demo-operateur` | Même accès à l'importation, rôle Opérateur de suivi affiché |
| Deuxième onglet sur importation | Même session restaurée sans nouvelle saisie |
| Déconnexion dans le deuxième onglet | Confirmation dans cet onglet ; premier onglet renvoyé à connexion avec message de session expirée ou fermée |

La dernière vérification invalide **réellement** la session côté serveur par
déconnexion d'un autre onglet. Le délai naturel de 30 minutes n'a pas été attendu
et n'est pas revendiqué comme testé en temps réel. Le refus de `/suivi` est celui
de React, à partir du vrai rôle renvoyé par Spring ; ce n'est pas une capture
d'un HTTP 403 d'une API de suivi inexistante. Aucun défaut JavaScript n'a été
observé dans les journaux de console consultés.

Le formulaire a été inspecté en écran étroit (largeur naturelle de la fenêtre)
et en bureau 1280 × 900 ; le réglage temporaire a été réinitialisé.
Les comptes n'ont pas été recréés ou réinitialisés. Pour les essais automatisés
du navigateur, leurs secrets DPAPI ont été transmis par un échange temporaire
chiffré RSA, sans fichier en clair ni affichage ; les fichiers de transfert ont
été supprimés et les variables privées libérées après vérification.

Observations conservées : [vérification navigateur](security/c3-16-browser-checks.json).

## Captures PFA réelles

| Fichier | Légende possible |
| --- | --- |
| [Connexion bureau](captures/c3-16-connexion-bureau.jpg) | Interface React de connexion CardioView suivant la charte bordeaux. |
| [Connexion écran étroit](captures/c3-16-connexion.jpg) | Adaptation du formulaire de connexion à une fenêtre étroite. |
| [Identifiants invalides](captures/c3-16-identifiants-invalides.jpg) | Refus réel du backend après un mot de passe incorrect. |
| [Responsable connecté](captures/c3-16-responsable-importation.jpg) | Responsable authentifié accédant à l'aperçu CSV existant. |
| [Opérateur connecté](captures/c3-16-operateur-importation.jpg) | Opérateur authentifié avec son rôle visible et accès à l'importation. |
| [Accès refusé](captures/c3-16-acces-refuse.jpg) | Garde React refusant l'URL de suivi au rôle Responsable. |
| [Déconnexion](captures/c3-16-deconnexion.jpg) | Confirmation de fermeture de session. |
| [Session fermée](captures/c3-16-session-fermee.jpg) | Autre onglet protégé après invalidation réelle de la session. |

Ces images proviennent du navigateur, sans retouche ni valeurs d'import inventées.
Elles ne montrent aucun mot de passe. Elles ne prouvent pas un import depuis React :
le bouton d'envoi est conservé désactivé, son raccordement restant hors de C3-16.

Pour refaire les captures, ouvrir la connexion, utiliser un des comptes locaux,
puis se déconnecter. Les secrets restent dans `tmp/auth-c3-15/*.credential.xml`,
chiffrés pour le compte Windows courant. Leur usage est décrit dans
[le contrat C3-15](authentification.md#comptes-locaux). Ils ne figurent pas dans Git.

## Données et arrêt

Relecture SQL exécutée avec `database/verify-security.sql`, dans une transaction
READ ONLY terminée par ROLLBACK : [sortie réelle](security/c3-16-database-checks.txt).
V1/V2/V3 appliquées, trois utilisateurs inchangés, séance 1 et **481 mesures**
conservées, avec 481 index et temps distincts. Aucun import n'a été exécuté par
ces essais navigateur et aucune donnée métier n'a été modifiée.

La livraison s'arrête à C3-16 et attend la validation de Yasmine.
