# C3-07 — Import transactionnel des séances et mesures

## Relations mises en œuvre

```mermaid
erDiagram
    UTILISATEUR ||--o{ SEANCE : cree
    SEANCE ||--o{ MESURE : contient
```

Une séance a exactement un créateur et chaque mesure appartient à exactement une
séance. Les clés étrangères `seance.createur_id` et `mesure.seance_id` sont non nulles.
Ce sous-ensemble reprend les classes `Utilisateur`, `Seance`, `Mesure` et
`SourceType` de la figure 3.1 du rapport. L'import ne crée pas d'exécution : une
relecture future pourra utiliser la même séance sans recopier ses mesures.
Rôles, exécutions, configuration de simulation et résultats de modèles restent
aux étapes correspondantes. L'ambiguïté sur ConfigurationSimulation n'est pas tranchée ici.

| Table | Contenu ajouté pour C3-07 |
| --- | --- |
| `utilisateur` | Identité du créateur, login unique, hash de mot de passe, état actif |
| `seance` | Source, créateur, date d'import UTC, fichier et référence source, SHA-256, octets CSV originaux, bilan JSON et compteurs |
| `mesure` | Index dans le CSV source, temps, HR en bpm, qualité technique et première ligne physique du CSV |

La table existante `flyway_schema_history` conserve l'historique V1/V2. Les
séquences `seance_seq` et `mesure_seq` allouent les identifiants par blocs pour les
insertions groupées. Des trous dans les identifiants après un rollback sont normaux ;
ils ne représentent pas des mesures manquantes.

## Précision et provenance

Les attributs `elapsedSeconds` et `bpm` du diagramme sont persistés en
**`NUMERIC` PostgreSQL sans échelle imposée**, avec **`BigDecimal` Java**, pour
préserver exactement les valeurs décimales fournies par C3-06. Cette précision
d'implémentation par rapport aux `double` de conception a été annoncée avant codage ;
aucune modification du rapport LaTeX n'a été faite.

Le CSV est lu une seule fois par le validateur C3-06, à travers un flux qui en
conserve les octets. Après validation globale réussie, ces mêmes octets servent
au SHA-256 et à l'archive `csv_content`. Aucun second téléchargement ni seconde
lecture d'un fichier susceptible d'avoir changé n'est nécessaire.

`index_mesure` est l'index logique **d'origine**, à partir de zéro, avant rejet
de lignes. Il n'est pas recalculé à partir de la liste filtrée. `csv_line_number`
indique séparément la première ligne physique : ces deux nombres diffèrent lorsque
des champs cités occupent plusieurs lignes. Une HR identique à deux temps différents
est conservée. Les trous dus aux rejets ne sont pas comblés ; le bilan complet et
le CSV original permettent d'en retrouver les motifs.

`qualite=VALIDATED` signifie uniquement que la ligne satisfait les contrôles
techniques CSV. Ce n'est pas une qualification clinique. `date_creation` est la
date d'import en UTC, pas une date d'acquisition inventée.

## Transaction et erreurs

1. `CsvImportService` appelle le validateur C3-06 et conserve le bilan.
2. Si `canProceed=false`, il renvoie `REJECTED` sans appeler le service de persistance.
3. Le bean distinct `ImportTransactionService` ouvre une vraie transaction Spring
   avec `@Transactional(rollbackFor=Exception.class)`.
4. Il verrouille le créateur, cherche un import identique, puis écrit la séance
   et toutes les candidates acceptées. Les lignes rejetées restent dans le bilan.
5. Un `flush` vérifie les contraintes SQL, puis le nombre de mesures est contrôlé.
6. Le reçu `IMPORTED` est renvoyé au coordinateur après validation de la transaction.
   Une exception provoque l'annulation de toute la séance et de toutes ses mesures.

La séparation en deux beans évite un appel interne qui contournerait le proxy
transactionnel Spring. Les tests d'intégration n'ont pas de transaction englobante
de test : ils observent les vrais commits et rollbacks du service dans PostgreSQL.

## Unicité et réimportation

- `UNIQUE(seance_id, index_mesure)` empêche de répéter un index dans une séance.
- `UNIQUE(seance_id, elapsed_seconds)` empêche de répéter un instant avec un autre index.
- `UNIQUE(createur_id, csv_sha256)` empêche le réimport du même contenu, octet pour
  octet, pour le même créateur. Une nouvelle commande renvoie `ALREADY_IMPORTED`,
  la séance existante et **zéro nouvelle mesure** ; les métadonnées originales ne changent pas.
- Le verrou de ligne du créateur sérialise ses imports concurrents. La contrainte
  SQL reste une seconde protection indépendante.
- Des créateurs distincts peuvent importer le même fichier dans leurs propres séances.
  Un fichier dont les octets diffèrent, même seulement par ses fins de ligne,
  est une source distincte ; la déduplication entre fichiers n'est pas sémantique.

Des contraintes SQL vérifient aussi les clés étrangères, les index non négatifs,
les temps non négatifs et finis, les HR positives et finies, ainsi que la cohérence
des compteurs d'une séance importée.

## Identité locale de démonstration

La commande locale utilise `local-import-c3-07`, créée dans la même transaction
que le premier import valide. Cette identité est **inactive** et son mot de passe
aléatoire est haché avec BCrypt, sans être affiché ni conservé en clair. Elle ne
permet aucune connexion. Aucun rôle applicatif ou permission n'est fixé ici.

Le point d'entrée normal `importCsv` exige l'identifiant d'un créateur existant.
L'authentification et les contrôles d'accès viendront dans leur tâche ; toutes les
routes métier HTTP restent actuellement fermées. Le mode local n'est pas un endpoint public.

## Commande locale

Depuis la racine, dans PowerShell, avec PostgreSQL CardioView sur 55432 :

```powershell
docker compose up -d --wait postgres
.\scripts\Import-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/imports/c3-07-bidmc01.json -SourceReference 'https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv'
```

La commande démarre un contexte Spring **sans serveur web**, applique les migrations
nécessaires et appelle le vrai service. Elle écrit le reçu JSON et ferme son contexte.
Codes de sortie : 0 pour `IMPORTED` ou `ALREADY_IMPORTED`, 1 pour CSV `REJECTED`,
2 pour erreur d'exécution ou d'écriture du reçu. Une erreur après un import déjà
validé en base le précise explicitement ; une répétition du fichier reste idempotente.

## Tests PostgreSQL isolés

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend test -Dcardioview.integration=true "-Dcardioview.csv=$cardioCsvPath"
docker compose --profile test stop postgres-test
```

Le service `postgres-test`, activé seulement par le profil Compose `test`, utilise
le port **55433** et une mémoire temporaire pour ses données. Sa base se nomme
`cardioview_test_c3_07`. Les tests vérifient ce nom avant tout nettoyage et ne
tronquent jamais les tables de la base de développement. Sans l'option
`cardioview.integration=true`, cette classe d'intégration est ignorée.

Les résultats réels, y compris les données conservées sur 55432, sont dans
`verification-C3-07.md`.

## Références

- Rapport de conception, figure 3.1 et section 3.5 (PDF fourni par Yasmine).
- [Transactions Spring : annulation](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/rolling-back.html)
- [Verrous Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html)
- [Types numériques PostgreSQL 18](https://www.postgresql.org/docs/18/datatype-numeric.html)
