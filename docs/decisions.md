# Décisions et points à valider

## Périmètre de cette livraison

Section 3.1 et tâche C3-05 explicitement validées par Yasmine. La tâche courante
est C3-06, validation CSV et bilan (section 3.2), en attente de validation.
Les trois documents ont été lus :
le cahier corrigé régit les obligations, le rapport de 32 pages l'architecture,
le design et la numérotation, le guide l'ordre du travail. Le texte de demande
de Yasmine limite explicitement cette première livraison à l'initialisation.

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

1. **ConfigurationSimulation** : figure 3.1 (page PDF 27) reliée à `Execution`,
   alors que le texte page PDF 28 et le guide parlent de l'association aux séances
   simulées. Ne pas décider du propriétaire JPA avant validation UML 3.4/3.5.
2. Cardinalités du lien utilisateur–exécution peu explicites sur la figure :
   confirmer l'opérateur obligatoire et les droits sur les séances.
3. Noms des rôles et matrice exacte de permissions à confirmer avec l'encadrant.
4. Authentification REST et WebSocket (session, CSRF, identité de service IoT),
   destinations et contrats JSON à stabiliser avant leur implémentation.
5. Seuils/classes XGBoost, horizon ARIMA, taille des fenêtres, gestion des lacunes,
   cadence et objectif de latence : propositions seulement, non codées ici.

Ces points n'affectent pas le socle technique livré. Le rapport LaTeX est inchangé.

## Documentation technique consultée

- [Spring Boot 3.5 : exigences Java/Maven](https://docs.spring.io/spring-boot/3.5/system-requirements.html)
- [Vite : démarrage](https://vite.dev/guide/)
- [FastAPI : serveur Uvicorn](https://fastapi.tiangolo.com/deployment/manually/)
