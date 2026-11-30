# Décisions et points à valider

## Périmètre de cette livraison

Section 3.1 et tâches C3-05/C3-06 explicitement validées par Yasmine. La tâche
courante est C3-07, import transactionnel PostgreSQL, en attente de validation.
Les trois documents ont été lus :
le cahier corrigé régit les obligations, le rapport de 32 pages l'architecture,
le design et la numérotation, le guide l'ordre du travail. Le texte de demande
de Yasmine limite explicitement cette première livraison à l'initialisation.

## Choix pour C3-07

- Examiner à nouveau la figure 3.1 et implémenter seulement le sous-ensemble
  Utilisateur → Seance → Mesure. Créateur et séance sont des associations
  obligatoires. Les rôles, exécutions, simulations et modèles restent à leurs tâches.
- Conserver les noms métier et les cardinalités. Persister temps/HR en
  `NUMERIC` sans échelle imposée et `BigDecimal` plutôt qu'en flottants, pour
  satisfaire la conservation exacte des valeurs originales. Cette précision
  des types `double` du diagramme a été annoncée avant codage, sans changer le LaTeX.
- Réutiliser le validateur C3-06. Ajouter l'index logique source à son DTO
  temporaire pour conserver les trous de lignes rejetées et distinguer index/ligne physique.
- Valider avant toute persistance, puis utiliser un bean transactionnel séparé,
  avec rollback sur exception. Ne jamais transmettre de candidates d'un fichier bloqué.
- Archiver dans la séance les octets CSV exacts, le SHA-256, la référence source,
  le bilan complet et ses compteurs. Le temps d'import est stocké en UTC.
- Imposer les unicités séance/index et séance/temps. Un même fichier, octet pour
  octet, est unique par créateur ; une répétition renvoie la séance existante.
  Un verrou du créateur couvre aussi les imports concurrents.
- La commande locale crée dans la transaction une identité technique inactive,
  avec BCrypt d'une valeur aléatoire non conservée. Aucun compte humain, rôle
  applicatif, connexion ou permission n'est décidé ici.
- Tester les vraies transactions PostgreSQL 18.7 dans un conteneur éphémère sur
  55433, séparé du projet sur 55432. Vérifier le nom de base avant chaque nettoyage.
- Garder la seule séance réelle et ses 481 mesures dans la base du projet ;
  les fichiers construits de test ne créent aucune séance artificielle dans cette base.
- Conserver l'export complet de mesures localement et hors Git ; les reçus,
  contrôles, échantillons SQL et bilans sont les preuves versionnables.
- Commit local de C3-06 validée : `abaaef4`. Branche de travail :
  `codex/c3-07-import-transactionnel`. Aucun push ni changement de main.

Les relations, garanties et commandes sont détaillées dans `docs/import-transactionnel.md`.

## Choix pour C3-06

- Développer le service de validation dans le backend Java, en reprenant les
  constats et tests de C3-05. Le rapport d'audit et le SHA-256 du CSV réel servent
  de référence au test Java sur les données réelles.
- Ajouter Apache Commons CSV 1.14.1, version publiée vérifiée dans la documentation
  officielle, pour ne pas réimplémenter les champs cités et les guillemets CSV.
- Exposer un service Spring et une commande locale, pas une route publique ou un
  écran d'import : l'authentification, les API et le formulaire ne sont pas cette tâche.
- Fixer le profil initial à UTF-8/virgule/`Time [s]`/`HR`, avec BOM facultatif,
  espaces d'en-tête retirés, autres colonnes autorisées. Aucune substitution HR par PR/PULSE.
- Rejeter valeurs absentes/non numériques/non finies, temps négatifs, HR non
  positives, mauvais nombre de colonnes et instants dupliqués. Aucun seuil clinique
  supérieur, aucun tri correctif ni aucune imputation. Ces règles ont été annoncées
  avant leur implémentation et sont soumises à la validation de cette tâche.
- Bloquer le fichier entier en cas d'en-tête inexploitable, de lecture impossible,
  de retour temporel en arrière ou d'absence de ligne utilisable. Les lacunes et
  irrégularités de cadence sont des avertissements explicites.
- Distinguer `rowsAccepted` (candidates valides individuellement) et `canProceed`
  (fichier globalement exploitable). Aucun résultat bloqué ne fournit de mesures
  utilisables au futur appelant. Toujours vérifier `lues = acceptées + rejetées`.
- Limiter techniquement la lecture à 10 Mio / 100 000 lignes et les nombres à
  128 caractères, avec refus explicite des dépassements. Une lecture interrompue
  conserve seulement des compteurs partiels, marqués par `allRowsRead=false`.
- Ne créer aucune table, migration métier ou entité JPA et ne pas démarrer C3-07.
- Enregistrer localement C3-05 validée (`c6405f5`), puis travailler sur
  `codex/c3-06-validation-csv`. Aucun push ni changement de `main`.

Le détail du contrat est dans `docs/validation-csv.md` et les résultats réellement
exécutés dans `docs/verification-C3-06.md`.

## Choix pour C3-05

- Suivre la prochaine tâche numérotée du guide : C3-05. Elle ne nécessite pas
  encore d'entité JPA ni de résoudre l'association ConfigurationSimulation.
- Utiliser un outil Python autonome avec la bibliothèque standard pour étudier
  le CSV. Ce choix d'outillage d'audit a été annoncé avant création des fichiers.
  La future validation et l'import métier restent à réaliser dans le backend Java.
- Acquérir uniquement `bidmc_01_Numerics.csv` v1.0.0 depuis PhysioNet, avec licence
  et contrôle SHA-256 officiel. Le fichier brut reste dans `data/`, ignoré par Git.
- Conserver les octets d'origine. Nettoyer les espaces des noms de colonnes pour
  les identifier, sans réécrire le CSV. Sélectionner HR, jamais PULSE ou PR à sa place.
- Classer les cellules vides et marqueurs `NaN`, `NA`, `N/A`, `null` comme absents
  pour l'audit ; distinguer les textes non numériques et les valeurs infinies.
  Ce classement technique ne fixe pas les règles d'acceptation de l'import C3-06.
- Vérifier la grille temporelle de 1 seconde décrite par la source officielle,
  sur l'étendue observable. Aucune interpolation, suppression, correction de bpm
  ni interprétation clinique n'est appliquée.
- Versionner le code et les rapports d'audit ; conserver les données brutes hors Git.
- Enregistrer localement le socle 3.1 validé (`99f4d87`), puis créer la branche
  `codex/c3-05-audit-bidmc`. Ne pas fusionner dans `main` ni pousser sur GitHub.

## Choix d'initialisation

- Dossier déjà ouvert et vide, avec `.git` local sans commit ni remote : réutilisé,
  relié au dépôt existant plutôt que cloné dans un second sous-dossier.
- GitHub vérifié vide par `git ls-remote`, puis `git fetch origin`.
- `main` : commit initial vide ; travail sur `codex/initialisation-3-1`. Aucun push.
- JDK 21 disponible ; Spring Boot **3.5.16**, branche stable compatible Java 21.
  Maven parent partagé pour aligner les deux services Java. Pas de changement
  des frameworks imposés. Les versions finales frontend sont verrouillées par npm.
- Vite **8.4.0**, plugin React **6.3.0**, React/JavaScript, routeur et Recharts.
  Node 20.19.6 satisfait les moteurs déclarés par Vite.
- PostgreSQL **18.7**, comme l'installation locale ; instance de projet isolée
  par Docker sur **55432**, sans modifier les services existants sur 5432 et 5433.
  Le premier démarrage sur 5433 a échoué (port occupé) ; configuration corrigée.
- Flyway initialise le schéma, sans tables métier. `ddl-auto=validate`.
- Python local **3.14.2** pour le socle FastAPI seulement. La compatibilité de la
  pile scientifique sera vérifiée au chapitre 4 ; aucune version ML n'est imposée ici.
- Compose limité à PostgreSQL. L'orchestration des cinq composants vient après
  le premier parcours fonctionnel (guide C3-31).
- Sécurité initiale : seul le point de santé est public ; toutes les autres
  routes Java sont fermées. Cela ne réalise pas encore BF1/BF2.
- Le thème reprend bordeaux, rose clair, fond gris, en-tête et navigation latérale
  des maquettes. L'écran actuel indique la préparation et n'affiche aucune donnée fictive.

## Ambiguïtés à résoudre avant les tâches concernées

### Authentification React C3-16

- C3-15 validée est conservée localement dans `fdb88c6`. Reprise sur la branche
  C3-16 déjà préparée, en réutilisant le formulaire C3-08 et les API C3-15.
- Session en mémoire React restaurée par `/auth/me`, cookie opaque HttpOnly,
  CSRF obtenu avant chaque POST ; aucun assouplissement backend.
- Deux rôles autorisés sur l'importation, contrôle des URL de suivi selon la
  matrice existante, aucune création des futures pages métier.
- Signal inter-onglets sans secret et nouvelle vérification serveur, réponses
  anciennes ignorées. Pas de heartbeat maintenant artificiellement la session.
- L'aperçu et les bilans C3-08 sont conservés. Seul le message de raccordement
  est actualisé ; le bouton d'envoi ne réalise pas d'import dans C3-16.
- Les captures proviennent du vrai navigateur ; la session a été réellement
  invalidée par un autre onglet, sans attendre ni prétendre avoir attendu 30 minutes.
- Le contrat backend C3-15 ci-dessous reste inchangé ; les limites historiques
  concernant l'absence de connexion React sont remplacées par la livraison C3-16.

### Authentification C3-15

- Yasmine a explicitement demandé C3-15 avant C3-09, après validation de C3-08.
  Les deux noms de rôles et l'import pour chacun sont confirmés pour cette tâche.
- Session serveur, cookie HttpOnly/SameSite=Lax, CSRF conservé, BCrypt coût 12.
  La connexion utilise le filtre standard Spring, sans page HTML automatique.
- V3 ajoute `Role` et la relation plusieurs-à-plusieurs avec `Utilisateur`.
  L'identité technique C3-07 reste inactive, sans rôle ; ses mesures sont conservées.
- Un adaptateur REST minimal expose le service d'import existant pour tester
  les permissions réelles. Le créateur vient de la session, jamais du client.
  Un bilan n'est accessible qu'au créateur ; aucun partage global n'est présumé.
- L'état actif et les rôles sont relus à chaque requête authentifiée. Les autres
  API et les WebSocket restent fermés ; C3-16 et C3-09 ne sont pas commencées.
- Les comptes de démonstration ont des secrets aléatoires chiffrés par Windows
  sous `tmp`, hors Git ; aucune inscription publique ni gestion complète des comptes.
- Les limites d'API décrites dans C3-08 ci-dessous correspondent à cette étape
  historique. Le contrat actuel est `docs/authentification.md` ; le raccordement
  React à la connexion et à l'import n'est pas réalisé par C3-15.

### Interface d'import C3-08

- Le backend a un validateur et un import transactionnel Java, mais aucun
  contrôleur HTTP de validation/import ni utilisateur connecté. Seule la santé
  est publique. L'interface réutilise les formats JSON de ces services et le
  client HTTP existant pour la santé ; elle ne contourne pas Spring Security.
- L'aperçu est une lecture locale des chaînes originales, via Papa Parse 5.7.1.
  Il signale les cellules absentes/non numériques sans reproduire le validateur
  métier Java, sans interpolation et sans écrire dans la base.
- Les bilans Java sont chargés explicitement comme rapports existants. Un reçu
  avec SHA-256 doit correspondre aux octets, au compte et aux colonnes du CSV.
  L'empreinte établit une concordance de fichier, pas une signature du rapport.
  Sans empreinte, l'association au CSV est indiquée comme non vérifiable.
- Le choix libre des colonnes sert à l'aperçu ; le validateur existant attend
  encore `Time [s]` et `HR`. Il faut définir puis implémenter le contrat HTTP de
  correspondance, les erreurs et l'identité du créateur avant un envoi réel.
- Le champ « nom de séance » de la maquette n'a pas de propriété correspondante
  dans le modèle détaillé livré en C3-07 : aucun champ non persisté n'est présenté
  comme enregistré. Les actions vers Séances attendent leurs tâches.
- C3-09 n'est pas commencée. Les preuves SQL de C3-07 sont seulement relues avec
  SELECT, dans une transaction READ ONLY terminée par ROLLBACK.

### Autres étapes

1. **ConfigurationSimulation** : figure 3.1 (page PDF 27) reliée à `Execution`,
   alors que le texte page PDF 28 et le guide parlent de l'association aux séances
   simulées. Ne pas décider du propriétaire JPA avant validation UML 3.4/3.5.
2. Cardinalités du lien utilisateur–exécution peu explicites sur la figure :
   confirmer l'opérateur obligatoire et les droits sur les séances.
3. Autres permissions/partages entre utilisateurs à confirmer ; les deux rôles
   et leur accès à l'import sont désormais implémentés selon la demande de Yasmine.
4. Authentification WebSocket, identité IoT, destinations et messages à stabiliser ;
   l'authentification REST par session et CSRF est documentée en C3-15.
5. Seuils/classes XGBoost, horizon ARIMA, taille des fenêtres, gestion des lacunes,
   cadence et objectif de latence : propositions seulement, non codées ici.

Ces points n'affectent pas le socle technique livré. Le rapport LaTeX est inchangé.

## Documentation technique consultée

- [Spring Boot 3.5 : exigences Java/Maven](https://docs.spring.io/spring-boot/3.5/system-requirements.html)
- [Vite : démarrage](https://vite.dev/guide/)
- [FastAPI : serveur Uvicorn](https://fastapi.tiangolo.com/deployment/manually/)


## C3-18 — Choix de persistance retenus après lecture du rapport actualisé

La figure 3.1 du rapport « Anomalies ARIMA XGBoost » (page PDF 28) et le guide
C3-18 précisent les points de persistance laissés ouverts plus haut :
configuration référencée par Execution, réservée aux séances simulées et non
partagée ; opérateur obligatoire ; plusieurs exécutions indépendantes pour
une séance. Une exécution PREPARED n'a pas encore de date de début.

V4 ajoute uniquement configuration_simulation, execution et resultat_modele,
ainsi que la clé unique (seance.id, source) nécessaire pour garantir par FK
la cohérence du mode. Les droits, transitions d'état et sauvegardes groupées
restent à développer dans les tâches de services/API autorisées plus tard.
Aucune opération UML de pilotage ou d'analyse n'est implémentée en C3-18.

Voir verification-C3-18.md pour les correspondances, tests, limites et preuves.
Les bases 55432 et 55434 restent en V3 et leurs lignes sont inchangées ;
seule la base isolée 55435 a reçu V4. Le rapport LaTeX reste inchangé.
