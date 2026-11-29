# C3-15 — Authentification et sécurité Spring Boot

## Livraison et périmètre

Vérification effectuée le **29 novembre 2026**. C3-08 est validée et conservée
dans le commit local `631c13a`. La branche `codex/c3-15-authentification` contient
C3-15 en attente de validation. Yasmine a explicitement demandé cette tâche
avant C3-09. C3-09 et C3-16 ne sont pas commencées ; aucun fichier React, rapport
LaTeX ou distant GitHub n'est modifié par cette livraison.

Le backend C3-15 est réellement démarré sur **127.0.0.1:8080** ; PostgreSQL
reste sur **55432** et Vite sur **5173**. L'écran d'import existant reste local
et son bouton d'envoi reste désactivé jusqu'au raccordement frontend.

## Code et relations

| Fichiers créés/modifiés | Explication |
| --- | --- |
| `domain/Role.java`, `Utilisateur.java` | Entité Role conforme au diagramme, association plusieurs-à-plusieurs, `possedeRole(code)`, hash exclu de la sérialisation. |
| `db/migration/V3__authentication_roles.sql` | Tables `role` et `utilisateur_role`, clés étrangères, unicité et deux codes autorisés. Aucun mot de passe/compte dans la migration ; V2 inchangée. |
| `persistence/RoleRepository.java`, `UtilisateurRepository.java`, `SeanceRepository.java` | Chargement des rôles avec les comptes et vérification du propriétaire de séance. |
| `auth/PasswordConfiguration.java` | BCrypt coût 12, compatibilité des hashes précédents, refus de dépasser 72 octets UTF-8. |
| `auth/CardioUser.java`, `AccountDetailsService.java` | Principal sans lien JPA, profil sans hash, lecture des comptes PostgreSQL, refus des comptes inactifs/sans rôle. |
| `config/SecurityConfig.java`, `auth/AuthController.java`, `SecurityResponses.java` | Filtres Spring de connexion/déconnexion, endpoints CSRF/profil, sessions, réponses JSON 401/403, autorisations HTTP et par méthode. |
| `auth/ActiveAccountFilter.java` | Relit l'état et les rôles avant les requêtes authentifiées ; révocation des droits sans attendre l'expiration de session. |
| `auth/AuthorizedImportService.java`, `SecureImportController.java`, `SeanceAccess.java` | Adaptateur protégé vers l'import C3-07 : créateur issu de la session, deux rôles autorisés, bilan privé au propriétaire. Garde de permission opérateur pour les futurs services de suivi, sans implémenter le suivi. |
| `auth/ApiErrorHandler.java` | Réponses contrôlées pour paramètres invalides, fichier absent ou trop volumineux. |
| `auth/AccountProvisioner.java`, `tools/AccountCli.java` | Création locale transactionnelle de comptes, hash du mot de passe et attribution explicite des rôles. Pas d'inscription publique ni d'API d'administration. |
| `application.yml`, `.env.example` | Écoute loopback par défaut, cookie HttpOnly/SameSite=Lax, expiration 30 min, réglage Secure pour HTTPS et limites multipart. |
| `scripts/New-LocalAccount.ps1`, `Initialize-DemoAccounts.ps1` | Saisie masquée/stdin et comptes locaux avec secrets aléatoires chiffrés par Windows hors Git. Aucun secret dans les arguments Java. |
| `scripts/Test-Authentication.ps1`, `database/verify-security.sql` | Contrôles HTTP réels et SQL en lecture seule, résultats conservés sans secrets. |
| `auth/AuthenticationIntegrationTest.java`, `PasswordEncodingTest.java`, `BootstrapTest.java` | Tests de sécurité réels sur PostgreSQL éphémère ; adaptation du test de démarrage sans base. |

Les chemins Java de production sont relatifs à
`backend/src/main/java/ma/emsi/cardioview/backend/`, sauf `tools/AccountCli.java`
dans le package voisin `ma.emsi.cardioview.tools`. La migration est sous
`backend/src/main/resources/` et les tests sous `backend/src/test/java/.../backend/`.
Les contrats détaillés et la matrice des permissions sont dans
[`authentification.md`](authentification.md). README, décisions et notice de tests
ont été actualisés.

Le modèle relationnel est désormais :

```text
Utilisateur (N) -- utilisateur_role -- (N) Role
Utilisateur (1) -- (N) Seance (1) -- (N) Mesure
```

Les deux rôles peuvent importer. Une personne peut les cumuler. Sans règle de
partage validée, un bilan est accessible seulement au créateur ; l'identité n'est
jamais fournie par un `createurId` client. Les autres API et WebSocket demeurent
fermés par défaut. Le choix des colonnes côté serveur reste canonique Time [s]/HR.

## Tests Maven réellement exécutés

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -o -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
```

Résultat final : **85 tests, 0 échec, 0 erreur, 0 ignoré**, `BUILD SUCCESS`.
JAR produit et copié sous `tmp/runtime/cardioview-backend-c3-15.jar` pour éviter
le verrouillage du JAR Maven par le serveur Windows. Les résultats agrégés lus
dans les rapports XML Surefire réels sont conservés dans
[`security/c3-15-test-results.json`](security/c3-15-test-results.json).

| Suite | Tests réussis |
| --- | ---: |
| AuthenticationIntegrationTest | 22 |
| PasswordEncodingTest | 4 |
| BootstrapTest | 4 |
| CsvReferenceFileTest | 1 |
| CsvValidationCliTest | 4 |
| CsvValidationServiceTest | 31 |
| CsvImportIntegrationTest | 14 |
| CsvImportServiceTest | 5 |
| **Total** | **85** |

Les **26 nouveaux tests** couvrent connexion correcte pour chaque rôle, refus
identique pour compte inconnu/mauvais mot de passe/inactif/sans rôle, profil et
session sans hash, BCrypt salé, limite UTF-8, rotation de session, CSRF réel,
déconnexion et fermeture de l'ancienne session après échec de connexion.
Ils vérifient aussi import réellement enregistré pour chacun des rôles,
falsification du créateur ignorée, absence de séance partielle, réimport sans
doublon, droits par propriétaire, refus d'un rôle inattendu, garde opérateur et
révocation/changement des rôles. Un troisième rôle n'est pas ajouté au modèle :
le cas d'autorité inconnue est injecté seulement dans une requête de test.

Les tests modifiant les données utilisent **cardioview_test_c3_07 sur 55433**,
avec contrôle du nom de base avant nettoyage. Les CSV construits sont des cas
de test ; le CSV BIDMC réel est également relu par les tests précédents. Aucun
nettoyage de test ne vise la base du projet.

Le premier lancement dans le bac à sable s'est bloqué pendant l'initialisation
Java/Mockito et a été arrêté. Le lancement complet hors bac à sable a réussi,
puis la vérification finale ci-dessus a réussi avec les derniers changements.
La base éphémère et l'outil de diagnostic ont été arrêtés après les contrôles.

## Vérifications HTTP sur le serveur démarré

Exécutées avec les deux comptes réels locaux, directement sur Spring Boot puis
à travers le proxy de React :

```powershell
.\scripts\Test-Authentication.ps1
.\scripts\Test-Authentication.ps1 -BaseUrl http://127.0.0.1:5173/api -OutputPath docs/security/c3-15-proxy-http-checks.json
```

| Contrôle, pour chacun des deux rôles | Résultat réel |
| --- | --- |
| Connexion valide | 200, profil et rôle attendus |
| Mot de passe incorrect | 401 |
| Profil sans session | 401 |
| POST de connexion sans CSRF | 403 |
| Ancien jeton CSRF utilisé après connexion | 403 |
| Cookie de session | HttpOnly et SameSite=Lax, identifiant renouvelé |
| Bilan de la séance 1 d'un autre créateur | 403 |
| Déconnexion avec nouveau jeton | 204 |
| Réutilisation de l'ancien cookie après déconnexion | 401 |

Preuves : [HTTP direct](security/c3-15-http-checks.json),
[HTTP via proxy](security/c3-15-proxy-http-checks.json).
Ces fichiers ne contiennent aucun secret, hash complet, cookie ou jeton CSRF.
Le script ne réalise aucun import dans la base du projet.

## PostgreSQL réellement relu

[`database/verify-security.sql`](../database/verify-security.sql) a été exécuté
dans une transaction READ ONLY terminée par ROLLBACK. Sortie réelle :
[`security/c3-15-database-checks.txt`](security/c3-15-database-checks.txt).

- V1, V2 et **V3 appliquées avec success=true**.
- Trois utilisateurs : compte technique historique inactif, `demo-responsable`
  actif avec RESPONSABLE_DONNEES et `demo-operateur` actif avec OPERATEUR_SUIVI.
- Les trois mots de passe stockés ont le format BCrypt ; aucun hash complet affiché.
- Séance **1**, toujours créée par `local-import-c3-07`, fichier BIDMC 01 :
  **481 mesures, 481 index distincts, 481 temps distincts**.
- Après les contrôles, le point de santé via React renvoie réellement
  `{"status":"UP","groups":["liveness","readiness"]}`.

Les secrets des deux comptes de démonstration sont conservés dans les fichiers
PSCredential chiffrés sous `tmp/auth-c3-15`, ignorés par Git et lisibles seulement
avec le compte Windows correspondant. La notice du contrat explique leur usage.

## Limites et arrêt

Aucun écran React de connexion ou raccordement d'import n'a été développé.
Les sessions sont locales au serveur et le transport HTTP est réservé au loopback
de développement ; HTTPS et cookie Secure sont nécessaires pour une exposition
distante. La gestion des comptes reste une commande locale explicite. Les règles
de partage entre utilisateurs et la messagerie WebSocket attendent leurs tâches.

La livraison s'arrête à C3-15 pour validation. Aucun push GitHub ni modification
du rapport LaTeX n'a été effectué.
