# Décisions et points à valider

## Périmètre de cette livraison

Section 3.1 uniquement, tâches C3-01 à C3-04. Les trois documents ont été lus :
le cahier corrigé régit les obligations, le rapport de 32 pages l'architecture,
le design et la numérotation, le guide l'ordre du travail. Le texte de demande
de Yasmine limite explicitement cette première livraison à l'initialisation.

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
