# Fichiers techniques construits — C3-06

Ces CSV sont des cas de démonstration artificiels du validateur, pas des données
de patients ni des enregistrements PhysioNet.

- `c3-06-mixed.csv` : 7 lignes, dont HR absente, HR non numérique et instant
  répété ; un trou temporel entre 4 et 6 secondes.
- `c3-06-backwards.csv` : retour de 2 à 1 seconde, bloquant pour le fichier entier.
- `c3-06-missing-hr.csv` : colonne HR absente ; PULSE ne doit pas la remplacer.

Les bilans JSON produits en exécutant le vrai service Java sont conservés sous
`docs/validation/`. Le CSV PhysioNet original reste dans `data/`, ignoré par Git.
