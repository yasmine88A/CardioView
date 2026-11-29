# Captures réelles PostgreSQL pour le rapport PFA

Les requêtes prêtes à ouvrir dans pgAdmin sont dans
[`database/captures-pfa.sql`](../database/captures-pfa.sql). Elles sont entièrement
en lecture seule. Le script complet démarre une transaction `READ ONLY` et la
termine sans écriture. Aucune donnée n'est ajoutée, modifiée ou supprimée.

## Connexion au bon serveur

Utiliser le PostgreSQL Docker de CardioView : hôte **127.0.0.1**, port **55432**,
base **cardioview**, utilisateur **cardioview**. Les serveurs sur 5432 et 5433
appartiennent à d'autres installations/projets et ne contiennent pas cette preuve.

Dans pgAdmin, réutiliser la connexion correspondante si elle existe. Sinon,
enregistrer une connexion locale nommée « CardioView local » avec ces paramètres.
Le mot de passe à saisir est la valeur `POSTGRES_PASSWORD` du fichier `.env` local ;
il n'est pas reproduit dans cette notice. La saisie dans pgAdmin reste manuelle.

## Captures du Query Tool

1. Sélectionner la base `cardioview` et ouvrir **Query Tool** depuis le menu
   **Tools** ou le menu contextuel de la base.
2. Ouvrir `database/captures-pfa.sql` dans l'éditeur SQL.
3. Sélectionner un seul `SELECT` correspondant à la capture souhaitée, puis
   exécuter la sélection. Les SELECT seuls sont également sans écriture.
4. Agrandir la grille **Data Output** pour rendre les colonnes lisibles et garder
   visibles la connexion/base, la requête et le résultat. Capturer cet écran.

| Capture | Preuve montrée | Résultat attendu à comparer avec la grille réelle |
| --- | --- | --- |
| A | Tables métier | `mesure`, `seance`, `utilisateur` dans le schéma `cardioview` |
| B | Migration | V1 et V2 appliquées, `success=true` |
| C | Relations SQL | `seance.createur_id → utilisateur.id` et `mesure.seance_id → seance.id` |
| D | Séance | Séance 1, source IMPORTED, fichier BIDMC 01, 481 lignes / 0 rejet / 481 mesures |
| E | Données enregistrées | Extraits réels, dont index 0 : temps 0 et HR 94 ; index 480 : temps 480 et HR 90 |
| F | Ensemble des mesures | 481 mesures, 481 index uniques, 481 temps uniques, intervalle 0–480 s |

Le fichier `docs/preuves-postgresql-c3-08.txt` conserve la sortie réellement relue
par `psql` lors de la préparation de C3-08. Il constitue un contrôle de référence,
pas une capture de pgAdmin. Les nombres doivent rester ceux affichés dans la base
lors de votre capture ; ne pas remplacer une grille par une maquette.

## Diagramme des relations depuis la base

Dans l'explorateur pgAdmin, développer `cardioview → Schemas → cardioview`.
Utiliser l'option de génération ERD pour ce schéma, ou ouvrir l'ERD de la table
`seance` avec ses tables liées. Le diagramme reconstruit depuis la base doit montrer :

```text
utilisateur (1) ─── (N) seance (1) ─── (N) mesure
```

Le schéma contient aussi la table technique Flyway ; elle peut être laissée hors
du cadrage. L'ERD est une visualisation : ne pas générer/exécuter un script de
création ou de modification depuis cet outil pour ces captures. La capture C du
Query Tool fournit déjà une preuve exacte des deux clés étrangères si l'ERD de
votre version de pgAdmin n'est pas disponible.

## Légendes possibles

- « Tables métier PostgreSQL créées par la migration Flyway V2 de CardioView. »
- « Relations entre créateur, séance et mesures, relues depuis les clés étrangères PostgreSQL. »
- « Séance BIDMC 01 importée et extrait des 481 mesures HR réellement enregistrées. »

Ces légendes décrivent C3-07. Elles ne prouvent pas une importation effectuée depuis
React, dont l'API HTTP n'est pas encore disponible à l'étape C3-08.

Sources des manipulations : [Query Tool pgAdmin](https://www.pgadmin.org/docs/pgadmin4/latest/query_tool.html)
et [ERD Tool pgAdmin](https://www.pgadmin.org/docs/pgadmin4/latest/erd_tool.html).
