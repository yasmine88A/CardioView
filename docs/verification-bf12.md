# BF12 · Surveillance BPM

Dans **Suivi**, l'opérateur consulte l'évaluation de la dernière position
confirmée de son exécution. La réponse de
`GET /api/executions/{id}/surveillance` est en lecture seule. Elle indique la
séance, l'exécution, la provenance, la mesure évaluée quand elle est exploitable,
le statut, les règles déclenchées et les paramètres utilisés.

## Règles expérimentales

| Variable d'environnement Spring Boot | Démonstration | Règle |
| --- | ---: | --- |
| `CARDIOVIEW_SURVEILLANCE_MIN_BPM` | 70 BPM | Déclenchement strictement sous cette valeur |
| `CARDIOVIEW_SURVEILLANCE_MAX_BPM` | 110 BPM | Déclenchement strictement au-dessus de cette valeur |
| `CARDIOVIEW_SURVEILLANCE_VARIATION_BPM` | 20 BPM | Déclenchement si la différence absolue dépasse ce seuil |
| `CARDIOVIEW_SURVEILLANCE_MAX_INTERVAL_SECONDS` | 5 s | Intervalle maximal inclusif entre les deux points comparés |

Les paramètres sont lus au démarrage. Les valeurs doivent être positives, avec
une limite basse strictement inférieure à la limite haute. Ils illustrent des
cas techniques contrôlés et restent à valider pour la démonstration pédagogique.

La variation compare la mesure actuelle à la précédente dans la même exécution.
La comparaison exige deux positions et deux indices source consécutifs, des
BPM positifs, une qualité technique `VALIDATED` et deux instants croissants.
Un intervalle trop long, un index source absent ou une mesure invalide empêche
cette comparaison. Les temps fractionnaires enregistrés restent exploitables.

- `ALERTE_POTENTIELLE` signifie qu'au moins une règle applicable est déclenchée.
  Un dépassement de limite reste évaluable avec la seule mesure actuelle valide.
- `NON_EVALUABLE` signale une mesure manquante ou invalide, ou un historique
  insuffisant pour la variation quand la mesure actuelle est dans la plage.
- `NORMAL` signifie qu'une comparaison était possible et qu'aucune règle
  n'a été déclenchée. L'indicateur reflète chaque nouvelle évaluation, y compris
  le retour à la normale après une alerte.

Les deux points sont bornés à la position déjà validée de l'exécution.
Pour les CSV, la lecture exploite uniquement le préfixe rejoué dans cette
exécution. Les mesures IoT sont limitées à son identifiant. Le filtre de
qualité technique ne requalifie aucune ligne de fichier.

L'indicateur actualise la dernière position au plus une fois par seconde
pendant la consultation. Les positions intermédiaires entre deux lectures
peuvent ne pas être affichées lors d'une relecture rapide. La fonctionnalité
ne journalise pas d'alertes et n'envoie pas de notification. Les résultats
sont des indications techniques de démonstration sans validité clinique.
