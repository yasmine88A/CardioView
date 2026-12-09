# C3-22 — Intégration du simulateur IoT

Voir le [lanceur Développement pour Windows](developpement-windows.md) pour démarrer et arrêter l’ensemble des services avec la vérification de la liaison IoT.

## Lien entre les services

Le simulateur Spring Boot ouvre une connexion WebSocket sur `/ws/iot`. Configurer
la même valeur `CARDIOVIEW_IOT_TOKEN` dans l'environnement privé des deux services.
Utiliser un jeton aléatoire encodé en base64url, généré à partir d'au moins 32 octets.
Le simulateur envoie le jeton dans l'en-tête HTTP `Authorization: Bearer …`. Sans
jeton configuré, le canal est fermé. Le backend refuse l'en-tête `Origin` d'un
navigateur et n'accepte qu'une connexion IoT active. Le cookie utilisateur
n'ouvre pas ce canal.

Régler `BACKEND_IOT_WS_URL` sur l'URL du backend. Le client et le serveur exigent TLS
hors de la boucle locale. `ws://localhost` et `ws://127.0.0.1` sont réservés au
développement sur une seule machine. Si un proxy termine TLS, il peut relayer la
connexion au backend sur la boucle locale.

Le backend envoie une commande `NEXT` à chaque échéance. Son premier message
pour une exécution contient les paramètres du générateur. Les messages suivants
réutilisent la séquence ouverte. Chaque réponse porte l'identifiant de demande,
de séance, d'exécution, l'indice et, quand l'échéance correspond à une mesure,
le point calculé. Le backend vérifie ces valeurs, la cadence, la fin et le BPM.
Les réponses en double ou hors de leur demande ne créent pas de point.

## Cycle de vie et données

- **Démarrer** vérifie qu'un simulateur est connecté. En son absence, REST répond
  503 avec `IOT_UNAVAILABLE` et l'exécution reste `PREPARED`.
- **Pause** suspend les demandes au générateur et **Reprendre** conserve la
  même séquence et l'intervalle restant. **Arrêter** libère la séquence.
- Si le lien tombe, si la réponse est invalide ou si elle n'arrive pas dans le
  délai de deux secondes après l'envoi, l'exécution est arrêtée et les points
  déjà enregistrés restent disponibles. Le simulateur se reconnecte pour
  accepter de nouveaux lancements, sans reprise automatique d'un ancien flux.
- La migration V5 ajoute la source et l'exécution aux mesures. Les mesures
  importées conservent leurs valeurs et leur ligne CSV. Une mesure simulée a
  une exécution, une source `SIMULATED` et un numéro de ligne CSV nul.
  PostgreSQL vérifie la cohérence du triplet séance/exécution/source ainsi que
  l'unicité de l'indice et du temps dans l'exécution.
- Le backend écrit la mesure simulée et sa position dans une même transaction.
  Le point est transmis à `/ws/suivi` après commit. Les commandes REST gardent
  leur protection CSRF. La relecture CSV continue de lire les lignes existantes.

## Vérification isolée

Exécuter `./scripts/Test-SqlVerification.ps1 -IncludeIotSmoke` pour lancer les
suites et un essai avec les deux JAR Spring Boot. Ce mode crée un PostgreSQL
jetable sur 55438 et vérifie son appartenance au projet de test avant de créer
les bases. Il arrête ses propres processus et retire ce conteneur en fin
d'essai. Les preuves SQL et les résultats restent dans `tmp/c3-20/`, ignoré
par Git.
