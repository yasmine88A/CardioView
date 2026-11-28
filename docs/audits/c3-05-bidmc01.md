# C3-05 — Audit du CSV

Fichier : `bidmc_01_Numerics.csv` (7644 octets).

SHA-256 : `27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5`.

Correspondance au manifeste fourni : **Oui**.

Lecture hors ligne, sans correction des données et sans import en base.

## Colonnes

En-tête lu : `Time [s], HR, PULSE, RESP, SpO2`.

Colonnes retenues : **Time [s]** (secondes), **HR** (bpm).
Autres colonnes ignorées pour les calculs : PULSE, RESP, SpO2.

## Échantillons réellement lus

### Début du fichier

| Ligne CSV | Time [s] | HR | PULSE | RESP | SpO2 |
| --- | --- | --- | --- | --- | --- |
| 2 | 0 | 94 | 93 | 25 | 97 |
| 3 | 1 | 94 | 93 | 25 | 97 |
| 4 | 2 | 94 | 93 | 25 | 97 |
| 5 | 3 | 92 | 93 | 26 | 97 |
| 6 | 4 | 93 | 93 | 26 | 97 |

### Fin du fichier

| Ligne CSV | Time [s] | HR | PULSE | RESP | SpO2 |
| --- | --- | --- | --- | --- | --- |
| 478 | 476 | 90 | 90 | 21 | 96 |
| 479 | 477 | 90 | 90 | 21 | 96 |
| 480 | 478 | 90 | 90 | 21 | 96 |
| 481 | 479 | 90 | 90 | 20 | 96 |
| 482 | 480 | 90 | 90 | 20 | 96 |

## Lecture complète

| Contrôle | Résultat observé |
| --- | --- |
| Lignes de données lues (hors en-tête) | 481 |
| Lignes avec un nombre de colonnes incorrect | 0 |
| Lignes avec temps et HR numériques finis | 481 |
| Premier / dernier instant (s) | 0.0 / 480.0 |
| Étendue temporelle (s) | 480.0 |
| Intervalle attendu utilisé pour le contrôle (s) | 1.0 |
| Temps absents / non numériques / non finis | 0 / 0 / 0 |
| Instants dupliqués / retours en arrière | 0 / 0 |
| Pas positifs différents de la cadence attendue | 0 |
| Points temporels absents sur la grille attendue | 0 |
| HR absentes / non numériques / non finies | 0 / 0 / 0 |
| HR minimum / maximum (bpm) | 88.0 / 95.0 |
| HR moyenne (bpm, arrondie pour l'affichage) | 91.318087 |

## Constats détaillés

Aucune anomalie détectée par les contrôles de cet audit.

## Interprétation

Les valeurs manquantes restent signalées ; elles ne sont ni imputées ni supprimées.
Les instants uniques sont triés seulement pour rechercher les trous ; les retours
en arrière sont comptés dans l'ordre original du fichier. Une grille irrégulière
rend le nombre exact de points temporels manquants indéterminé (`null` dans le JSON).
Une ligne peut porter plusieurs constats. Ces constats ne constituent pas un bilan
de lignes acceptées/rejetées pour un import. Aucun seuil clinique n'est appliqué.
Cet audit décrit ce fichier ; il n'évalue aucun modèle et ne valide pas tous les CSV.
