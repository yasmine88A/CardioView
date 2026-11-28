# Contrat de validation CSV — C3-06

## Portée

Le service Java `CsvValidationService` valide un flux et renvoie un résultat en
mémoire. Il ne possède aucun repository, aucune entité JPA et aucun accès à
PostgreSQL. La commande locale utilise ce même service, sans démarrer Spring.
Les routes métier restent fermées ; l'API et le formulaire viendront à leurs étapes.

Cette tâche réalise les contrôles et le bilan préparant BF3/BF4. L'enregistrement
transactionnel d'une séance et de ses mesures reste réservé à **C3-07**.

## Profil d'entrée repris de C3-05

- Texte UTF-8, BOM UTF-8 facultatif, séparateur virgule, en-tête obligatoire.
- Colonnes exactes `Time [s]` et `HR`, après retrait des espaces extérieurs de
  leurs noms. Leur ordre peut varier ; les colonnes supplémentaires sont ignorées
  pour les calculs mais doivent rester présentes dans chaque ligne.
- `PULSE`, `PR` ou une colonne au nom approchant ne remplacent jamais HR.
- Guillemets, virgules dans un champ cité, guillemets doublés et retours à la
  ligne dans un champ cité sont gérés par Apache Commons CSV **1.14.1**.
- Temps décimal fini, supérieur ou égal à zéro ; HR décimale finie, strictement
  positive. Aucun seuil clinique supérieur, diagnostic ou remplacement automatique.
- Cellule vide ou marqueur `NaN`, `NA`, `N/A`, `null` (sans distinction de casse) :
  valeur absente. Les valeurs infinies et les textes non numériques ont des motifs distincts.
- Calculs et comparaisons en `BigDecimal`, notamment pour considérer `1`, `1.00`
  et `1e0` comme le même instant.
- La cadence de référence BIDMC est de 1 seconde. Les différences positives sont
  signalées en avertissement, sans arrondir les temps ni ajouter des mesures.

Limites techniques locales : **10 Mio**, **100 000 lignes de données**,
**128 caractères pour une valeur numérique**. Elles bornent la lecture en mémoire
et ne sont pas des limites médicales. Les nombres qui débordent ou deviennent zéro
par sous-flux lors d'une conversion en `double` sont rejetés explicitement.

## Lignes rejetées et erreurs bloquantes

| Cas | Traitement |
| --- | --- |
| Valeur absente, non numérique, non finie ou hors représentation | Ligne rejetée, motif et colonne indiqués |
| Temps négatif ou HR non positive | Ligne rejetée, sans correction |
| Nombre de colonnes incorrect, ligne de données vide | Ligne rejetée et comptée |
| Instant déjà présent | Ligne ultérieure rejetée ; première ligne indiquée |
| Retour avant le plus grand temps déjà observé | Ligne rejetée **et fichier entier bloqué** |
| Temps plus espacés ou pas inférieur à 1 seconde | Avertissement ; pas de mesure artificielle |
| En-tête absent, incomplet, ambigu ou nom de colonne vide | Fichier bloqué ; lignes lisibles comptées et rejetées faute d'en-tête exploitable |
| Fichier vide ou aucune ligne de données | Fichier bloqué |
| Aucune ligne candidate valide | Fichier bloqué |
| UTF-8 invalide, syntaxe CSV illisible, erreur d'entrée/sortie | Fichier bloqué ; lecture signalée incomplète |
| Limite d'octets ou de lignes dépassée | Fichier bloqué ; lecture signalée incomplète |

Deux bpm identiques à des temps différents ne sont pas des doublons. Les instants
numériques sont contrôlés même si la HR de leur ligne est invalide. Un temps absent
ou une ligne mal formée ne permet pas de masquer un retour temporel ultérieur.
Les avertissements de cadence portent sur les instants présents dans le fichier,
indépendamment des rejets HR ; les mesures perdues à cause d'une HR invalide restent
visibles dans la liste des rejets. Les instants uniques sont triés uniquement pour
repérer les écarts, jamais pour corriger l'ordre des mesures.

## Sens du bilan JSON

| Champ | Signification |
| --- | --- |
| `rowsRead` | Enregistrements de données examinés, hors en-tête |
| `rowsAccepted` | Lignes candidates valides individuellement ; **jamais un nombre d'insertions** |
| `rowsRejected` | Lignes rejetées, comptées une seule fois malgré plusieurs motifs |
| `allRowsRead` | Vrai si toute la lecture a abouti ; faux si interrompue |
| `canProceed` | Vrai si lecture complète, au moins une candidate et aucune erreur bloquante |
| `blockingErrors` | Codes, messages et lignes des erreurs globales |
| `rejectedRows` | Une entrée par ligne rejetée, avec tous ses motifs |
| `warnings` | Lacunes et irrégularités conservées et signalées |
| `columns` | Noms de colonnes reconnus après retrait des espaces extérieurs |

L'invariant **`rowsRead = rowsAccepted + rowsRejected`** est vérifié dans le code.
Lors d'une lecture interrompue, les compteurs couvrent seulement le préfixe examiné,
pas une estimation du reste du fichier. Un enregistrement CSV syntaxiquement
illisible n'est pas compté comme une ligne entièrement examinée. Les numéros de
ligne indiquent la première ligne physique de l'enregistrement, y compris les
enregistrements contenant des champs cités sur plusieurs lignes.

Un fichier bloqué peut contenir des candidates individuellement valides. Son bilan
les compte pour expliquer le contenu, mais `CsvValidationResult.acceptedRows` est
alors **vide** : aucun futur appelant ne reçoit de mesures utilisables depuis ce
résultat bloqué. Quand le fichier est exploitable, la liste en mémoire contient
uniquement les candidates valides, dans leur ordre source. Toutes les collections
du résultat sont immuables.

## Exécution locale

Depuis la racine, dans PowerShell :

```powershell
.\scripts\Validate-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/validation/c3-06-bidmc01.json
```

Ce script prépare les classes et le classpath Maven, puis lance
`CsvValidationCli`. Il n'ouvre pas de serveur et n'utilise pas la configuration
datasource du backend. Le JSON peut aussi être affiché en omettant `-OutputPath`.
Le chemin d'entrée et le chemin du bilan doivent être distincts ; la source ne
peut pas être écrasée par le bilan.

Codes de sortie : **0** si `canProceed=true` (des rejets restent possibles et sont
affichés dans le bilan), **1** si le fichier est bloqué, **2** si la commande ne
peut pas s'exécuter, par exemple chemin inexistant ou destination égale à la source.

Les exemples de `tests/fixtures/csv/` sont entièrement construits. Les résultats
réellement exécutés et les commandes de test sont dans `verification-C3-06.md`.

## Références techniques

- [Apache Commons CSV : version publiée](https://commons.apache.org/proper/commons-csv/download_csv.cgi)
- [Configuration du parseur](https://commons.apache.org/proper/commons-csv/apidocs/org/apache/commons/csv/CSVFormat.Builder.html)
