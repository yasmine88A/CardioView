# C3-17 — Tests d'authentification et d'autorisations

Vérification réelle du **29 novembre 2026**, après validation de C3-16.
**98 tests backend + 74 tests frontend = 172 tests réussis**, aucun échec,
aucune erreur, aucun test ignoré. C3-17 a été validée par Yasmine ; aucune
fonctionnalité suivante n'est commencée dans la préparation des accès locaux.

## Résultats automatisés

| Suite backend | Tests | Échecs / erreurs / ignorés |
|---|---:|---:|
| AuthenticationHttpE2eTest, ajout C3-17 | 13 | 0 / 0 / 0 |
| AuthenticationIntegrationTest | 22 | 0 / 0 / 0 |
| PasswordEncodingTest | 4 | 0 / 0 / 0 |
| BootstrapTest | 4 | 0 / 0 / 0 |
| CsvReferenceFileTest, vrai CSV BIDMC local | 1 | 0 / 0 / 0 |
| CsvValidationCliTest | 4 | 0 / 0 / 0 |
| CsvValidationServiceTest | 31 | 0 / 0 / 0 |
| CsvImportIntegrationTest | 14 | 0 / 0 / 0 |
| CsvImportServiceTest | 5 | 0 / 0 / 0 |
| **Total Maven : BUILD SUCCESS** | **98** | **0 / 0 / 0** |

Frontend : **59 tests Node + 15 tests React/Vitest**, tous réussis. Ces tests
incluent les régressions CSV et les tests d'authentification ; les 172 tests ne
sont donc pas tous de nouveaux tests de sécurité.

Le [résumé structuré](security/c3-17-test-results.json) est extrait des vrais
rapports Surefire et de la [sortie frontend](security/c3-17-frontend-tests.txt).
Les [59 contrôles HTTP publiés](security/c3-17-http-e2e.json) appartiennent aux
13 nouveaux cas JUnit ; ils ne s'ajoutent pas au total de 172 tests.

## Matrice des vérifications demandées

### 1. Connexion valide et invalide

Les deux rôles obtiennent 200 ; mauvais mot de passe, identifiant inconnu et
compte inactif obtiennent 401 avec le même message. Profil anonyme refusé.
Vérifié par vrai HTTP/PostgreSQL de test, avec les comptes de démonstration sur
le serveur local directement et via Vite, et dans le navigateur.

### 2. Déconnexion et expiration

POST avec CSRF : 204 ; ancien cookie et profil après déconnexion : 401.
GET logout : 403, sans déconnexion. Expiration naturelle : 401 après
6 204 ms d'inactivité avec délai de test de 5 s. Le navigateur confirme
aussi la fermeture depuis un autre onglet et son message de reconnexion.

### 3. Droits du Responsable des données

Connexion et import autorisés ; bilan propre accessible ; bilan étranger
refusé ; rôle Opérateur demandé par le client ignoré. Garde de suivi refusée
et `/suivi` refusé côté React. HTTP pour les API existantes, test de méthode
pour `requireSuiviAccess` et navigateur pour la route React.

### 4. Droits de l'Opérateur de suivi

Connexion et import autorisés ; bilan propre accessible ; bilan étranger
refusé. Garde de suivi autorisée pour sa séance, refusée pour une séance
étrangère. HTTP pour les API existantes et test de méthode pour la garde.

### 5. Importation pour les deux rôles

Multipart réel : 201, deux mesures HR 94 et 95 vérifiées en SQL, créateur
issu de la session. Réimport : 200, zéro insertion ; CSV bloquant : 422,
aucune séance partielle. Base éphémère uniquement. Le navigateur confirme
l'accès à l'écran, sans envoyer de CSV.

### 6. Séances et opérations interdites côté backend

Bilans étrangers ou inconnus : 403 indifférencié, pour les deux rôles.
Import anonyme avec CSRF valide : 401. POST `/executions/1/demarrer` avec
CSRF valide : 403 pour les deux rôles. L'opération d'exécution n'est pas
implémentée : ce dernier contrôle prouve sa fermeture par défaut, pas le
fonctionnement d'une autorisation d'exécution future.

### 7. Protection des routes React

Anonyme sur `/importation` renvoyé vers `/connexion` ; Responsable sur
`/suivi` : « Accès refusé » ; chaque rôle voit son identité et l'importation
après connexion. Tests React réexécutés et contrôles réels dans le navigateur.

### 8. Protection CSRF

Connexion sans jeton ou avec jeton invalide : 403. Import sans jeton,
invalide ou datant d'avant la connexion : 403. Logout sans jeton : 403,
session conservée. Jeton frais : opération autorisée. Vrai HTTP et contrôles
supplémentaires des suites C3-15/C3-16 ; aucune protection désactivée.

### 9. Accès WebSocket

**Tests d'abonnement reportés : canaux non implémentés.** Aucun enregistrement
de canal, handshake ou gestionnaire de messages dans le backend actuel.

Les tests existants vérifient aussi BCrypt salé, comptes sans rôle, désactivation
d'un compte, changement/révocation de rôles sur une session existante et absence
d'authentification Basic. Le nouveau parcours HTTP confirme qu'une révocation
de tous les rôles ferme la session et empêche la reconnexion.

## Expiration : ce qui a réellement été testé

Le nouveau test démarre un vrai Tomcat avec `@SpringBootTest(RANDOM_PORT)`.
Une configuration imbriquée `@TestConfiguration`, absente du code livré, crée
des sessions avec `maxInactiveInterval=5` seulement pendant le cas d'expiration.
Après connexion et lecture du profil, le client attend **6 204 ms sans requête**.
Le prochain `GET /auth/me` retourne 401. Récupérer un nouveau jeton CSRF ne
réauthentifie pas le client : son import est encore refusé, sans écriture métier.
Le cas n'utilise pas logout. Les autres cas vérifient la durée habituelle de
**1 800 secondes** et la rotation de l'identifiant de session.

Le serveur local conserve ses **30 minutes**. Le navigateur n'a pas attendu
30 minutes : sa capture de « session expirée ou fermée » provient d'une vraie
déconnexion depuis un second onglet. Cette fermeture déclenche une nouvelle
vérification serveur puis masque la page privée du premier onglet.

Les cookies sont vérifiés HttpOnly et SameSite=Lax ; les réponses privées sont
`no-store`. Le serveur reste sur HTTP local : l'attribut Secure dépend de la
configuration HTTPS de déploiement prévue dans le contrat C3-15. Aucun essai
de déploiement HTTPS n'est revendiqué ici.

## Preuves sur le serveur du projet et dans le navigateur

Les scripts existants ont été exécutés sans nouvel import dans la base métier :

- [Backend direct, port 8080](security/c3-17-main-http.json).
- [Même backend via le proxy React, port 5173](security/c3-17-proxy-http.json).
- [Observations du navigateur](security/c3-17-browser-checks.json) : sept contrôles,
  tous confirmés, aucun avertissement ou erreur console observé.
- [Contrôle PostgreSQL en lecture seule](security/c3-17-database-checks.txt) :
  migrations V1, V2 et V3 réussies ; deux comptes actifs et le compte historique
  inactif ; une séance, **481 mesures, 481 index et 481 temps distincts**.

Captures JPEG prises sur la vraie application, sans retouche et sans secret :

| Capture | Usage pour le rapport |
|---|---|
| [Identifiants incorrects](captures/c3-17-identifiants-invalides.jpg) | Refus réel de connexion, champ mot de passe effacé. |
| [Responsable et importation](captures/c3-17-responsable-importation.jpg) | Rôle et accès à l'écran d'importation. |
| [Opérateur et importation](captures/c3-17-operateur-importation.jpg) | Second rôle et même accès autorisé. |
| [Accès refusé](captures/c3-17-acces-refuse.jpg) | Garde React de `/suivi` pour le Responsable. |
| [Session fermée](captures/c3-17-session-fermee.jpg) | Retour à la connexion après déconnexion dans un autre onglet. |

L'écran indique déjà que l'envoi CSV reste à raccorder : aucun résultat
d'importation depuis React n'est revendiqué. Les imports HTTP de cette
vérification sont exécutés dans `cardioview_test_c3_07` sur **55433**, avec des
données explicitement construites. La base du projet sur **55432** conserve
sa séance BIDMC historique et ses mesures. Le conteneur de test est arrêté
après vérification ; PostgreSQL du projet, Spring Boot et Vite restent disponibles.

Adresse locale : **<http://127.0.0.1:5173/connexion>**.

## Fichiers et fonctionnement du nouveau test

- `backend/src/test/java/ma/emsi/cardioview/backend/auth/AuthenticationHttpE2eTest.java` :
  vrai serveur sur port aléatoire, clients Java avec magasins de cookies séparés,
  récupération des vrais jetons CSRF, formulaires et multipart HTTP réels,
  assertions SQL après import et fixture d'expiration réservée au test.
  Le nettoyage exige le nom exact de la base éphémère avant toute opération.
  Les comptes utilisent des secrets aléatoires de test ; aucun secret local
  n'est copié dans le code ou les preuves.
- `docs/security/c3-17-*` : preuves de cette exécution. Le JSON HTTP contient
  les statuts attendus/observés et des booléens pour les cookies ; il exclut
  mots de passe, hashes, valeurs de cookies et jetons CSRF.
- `docs/captures/c3-17-*.jpg` : cinq captures réelles.
- `README.md`, `tests/README.md` et ce compte rendu : état de la tâche,
  commandes reproductibles et limites des vérifications.

Le code de production backend et frontend n'a pas été modifié pour cette tâche.
Les mécanismes C3-15/C3-16 ont été réutilisés. Aucun rapport LaTeX modifié,
aucun push GitHub, aucune autre fonctionnalité développée.

## Reproduire les contrôles

Depuis la racine du projet, avec les dépendances déjà installées :

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
$cardioEvidence = Join-Path (Get-Location) 'docs/security/c3-17-http-e2e.json'
mvn -B -o -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath" "-Dcardioview.securityEvidence=$cardioEvidence"
docker compose --profile test stop postgres-test
npm --prefix frontend test

.\scripts\Test-Authentication.ps1 -OutputPath docs/security/c3-17-main-http.json
.\scripts\Test-Authentication.ps1 -BaseUrl http://127.0.0.1:5173/api -OutputPath docs/security/c3-17-proxy-http.json
Get-Content database/verify-security.sql -Raw | docker compose exec -T postgres psql -U cardioview -d cardioview -v ON_ERROR_STOP=1
```

La propriété de preuve est facultative et n'accepte qu'une destination dans
`docs/security`. Le mode hors ligne Maven peut être retiré lors d'une première
installation. L'erreur SQL volontaire « Forced failure after first persisted
measurement » dans le journal des tests C3-07 vérifie l'annulation transactionnelle ;
elle n'est pas un échec de cette exécution.

## WebSocket : validation à reprendre ultérieurement

La dépendance WebSocket et l'URL prévue côté simulateur ne constituent pas des
canaux actifs. Aucun `@EnableWebSocket`, `@MessageMapping`, enregistrement STOMP
ou gestionnaire WebSocket n'est présent dans le backend. Les anciens tests qui
reçoivent 403 sur un simple GET `/ws/suivi` ou `/ws/iot` prouvent uniquement la
fermeture HTTP par défaut. Ils ne prouvent pas une autorisation d'abonnement.

Après implémentation, il faudra tester le handshake anonyme, les abonnements
interdits par rôle, l'accès à une exécution étrangère, le contrôle d'origine/CSRF
du transport retenu et la révocation/expiration pendant la connexion.
Ces tests restent explicitement à effectuer ; aucun canal n'a été ajouté pour C3-17.
