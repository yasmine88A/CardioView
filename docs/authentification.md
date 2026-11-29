# Authentification et autorisations — contrat C3-15

C3-15 est réalisée avant C3-09 à la demande de Yasmine, après validation de
C3-08. Aucun formulaire React de connexion C3-16 n'est ajouté.

## Modèle et mots de passe

La migration V3 ajoute `Role(id, code)` et la relation plusieurs-à-plusieurs
`utilisateur_role` du diagramme. La clé primaire composée interdit les associations
répétées ; deux clés étrangères et un code de rôle unique/contrôlé protègent la
relation. Les seuls codes sont `RESPONSABLE_DONNEES` et `OPERATEUR_SUIVI`.
`Utilisateur.possedeRole(code)` est implémentée. Un compte actif créé par le
service doit avoir au moins un rôle ; un compte sans rôle ne peut pas se connecter.

Les nouveaux mots de passe utilisent **BCrypt coût 12**, avec sel généré par
l'encodeur. Les anciens hashes BCrypt restent compatibles. Aucun hash n'est
retourné par l'API ; le hash du principal est effacé après connexion.
La création locale impose un mot de passe non blanc d'au moins 12 caractères,
limité à **72 octets UTF-8** : aucun dépassement n'est tronqué silencieusement.
Les identifiants, sensibles à la casse, ont 3 à 80 caractères parmi lettres ASCII,
chiffres, point, tiret et soulignement. Le nom est limité à 120 caractères.

Le compte technique `local-import-c3-07` demeure inactif, sans rôle. Sa séance et
ses 481 mesures restent conservées, sans réattribution à un compte de démonstration.

## Connexion et session

Le filtre de connexion standard Spring utilise `DaoAuthenticationProvider` et
les comptes PostgreSQL. Identifiant inconnu, mauvais mot de passe, compte inactif
et compte sans rôle donnent le même message de refus. La réponse est du JSON,
sans page automatique ni redirection HTML. HTTP Basic est désactivé.

La session est conservée en mémoire serveur, avec cookie **JSESSIONID**,
**HttpOnly**, **SameSite=Lax**, suivi par cookie uniquement et expiration après
**30 minutes d'inactivité**. Son identifiant est renouvelé à la connexion.
Un redémarrage du backend déconnecte les sessions ; aucune session distribuée
ou authentification JWT n'est ajoutée.

CSRF protège tous les POST, y compris connexion, import et déconnexion. Le client
obtient un jeton par GET puis le transmet dans l'en-tête indiqué. Il doit demander
un nouveau jeton après connexion, déconnexion ou échec de connexion.
La déconnexion invalide la session et supprime le cookie ; un échec de connexion
invalide également une éventuelle ancienne session authentifiée.

L'état actif et les rôles sont relus avant les requêtes authentifiées. Une
désactivation/suppression du compte ou la perte de tous ses rôles ferme l'accès.
Un changement de rôles apparaît dès la requête suivante.

Le serveur écoute **127.0.0.1** par défaut. HTTP est réservé au développement local ;
une exposition distante nécessite HTTPS et `SESSION_COOKIE_SECURE=true`.
Aucun secret n'est placé dans Git ou dans une variable publique `VITE_*`.

Références des mécanismes employés :
[form login](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/passwords/form.html),
[DaoAuthenticationProvider](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/passwords/dao-authentication-provider.html),
[CSRF](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html)
et [déconnexion](https://docs.spring.io/spring-security/reference/6.5/servlet/authentication/logout.html).

## API

Base Spring : `http://127.0.0.1:8080`. Le proxy Vite ajoute le préfixe `/api`
sur le port 5173, par exemple `/api/auth/me`.

| Méthode et chemin | Contrat | Autorisation |
| --- | --- | --- |
| `GET /actuator/health` | Santé sans détails sensibles | Publique |
| `GET /auth/csrf` | `{headerName, parameterName, token}` ; session créée si nécessaire | Publique |
| `POST /auth/login` | Formulaire URL-encodé : `login`, `password` ; retourne `{id, nom, login, roles}` | CSRF requis |
| `GET /auth/me` | Profil sans mot de passe/hash | Session valide |
| `POST /auth/logout` | HTTP 204 ; session invalidée | CSRF requis, POST uniquement |
| `POST /seances/import` | Multipart `file`, `sourceReference` facultatif ; reçu C3-07 | Un des deux rôles + CSRF |
| `GET /seances/{id}/bilan-import` | Reçu historique et bilan ; aucune écriture | Un des deux rôles + propriétaire |

L'adaptateur d'import permet de vérifier les permissions sur le vrai service
C3-07. Le créateur vient exclusivement de la session ; aucun `createurId` client
n'est utilisé. Le validateur C3-06, la transaction et l'unicité C3-07 sont réutilisés.
Les colonnes attendues restent **Time [s]** et **HR** : la correspondance libre des
colonnes côté serveur n'est pas développée ici. L'écran React d'import reste local.

Réponses : **201 IMPORTED**, **200 ALREADY_IMPORTED**, **422 REJECTED** avec
le vrai bilan. Le fichier est limité à 10 Mio et la requête multipart à 11 Mio.
Un reçu demandé par GET décrit l'import historique, sans nouvelle insertion.
Erreurs de sécurité : **401** (`AUTHENTICATION_REQUIRED` ou `INVALID_CREDENTIALS`),
**403** (`ACCESS_DENIED`, droit refusé ou jeton CSRF absent/invalide).
Toutes les autres routes, dont les WebSocket, restent fermées par défaut.

## Permissions

| Action | Responsable des données | Opérateur de suivi |
| --- | --- | --- |
| Connexion, profil, déconnexion | Oui | Oui |
| Import sous sa propre identité | Oui | Oui |
| Bilan de sa séance | Oui | Oui |
| Bilan d'une séance étrangère | Non | Non |
| Garde de permission pour le futur suivi d'une séance possédée | Non | Oui |

Une personne peut cumuler les deux rôles. En l'absence de règle de partage validée,
les séances sont **privées à leur créateur**. Une séance inexistante et une séance
étrangère donnent le même refus. Aucun rôle administrateur ni accès global
implicite n'est créé. `requireSuiviAccess` est une garde testée ; aucun suivi,
exécution ou abonnement WebSocket n'est développé.

## Comptes locaux

Depuis PowerShell 7 à la racine :

```powershell
.\scripts\New-LocalAccount.ps1 -Login 'mon-identifiant' -Nom 'Mon nom' -Roles 'RESPONSABLE_DONNEES'
# Deux rôles : -Roles 'RESPONSABLE_DONNEES','OPERATEUR_SUIVI'
```

Le mot de passe est demandé par saisie masquée puis transmis à Java par stdin,
jamais dans les arguments du processus. La commande refuse un login existant et
ne réinitialise aucun compte. Aucune inscription publique ou API d'administration
n'est créée : la gestion complète des comptes reste une extension du cahier.

`Initialize-DemoAccounts.ps1` crée `demo-responsable` et `demo-operateur` avec leurs
rôles respectifs. Les secrets aléatoires de 32 octets représentés en Base64 ne
sont pas affichés. Les `PSCredential` sont enregistrés sous
`tmp/auth-c3-15/*.credential.xml`, **hors Git et chiffrés par DPAPI**, pour le
compte Windows courant. Les fichiers existants ne sont pas écrasés ; les comptes
existants ne sont pas réactivés. Aucun compte n'est créé au démarrage normal du serveur.

Pour utiliser un compte sans copier son secret dans du code :

```powershell
$cardioCredential = Import-Clixml .\tmp\auth-c3-15\demo-operateur.credential.xml
# Dans le corps d'une requête uniquement :
# login = $cardioCredential.UserName
# password = $cardioCredential.GetNetworkCredential().Password
```

Les mots de passe visibles dans les tests Java sont des données construites
uniquement pour la base éphémère, pas ceux des comptes locaux.

## Vérification

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend verify '-Dcardioview.integration=true' "-Dcardioview.csv=$cardioCsvPath"
docker compose --profile test stop postgres-test

# Serveur C3-15 et comptes de démonstration déjà prêts :
.\scripts\Test-Authentication.ps1
```

Le script HTTP teste cookies, CSRF, profils, refus d'accès et déconnexion sans
importer de CSV ni écrire de mesures dans la base du projet. Son JSON ne contient
ni mot de passe, ni hash complet, ni jeton CSRF, ni cookie de session.
Les tests Java modifiant comptes et données utilisent exclusivement
**cardioview_test_c3_07 sur 55433**, avec garde sur le nom de base avant nettoyage.
`database/verify-security.sql` contrôle la base du projet en lecture seule.
