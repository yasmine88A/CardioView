# C3-23 — Sécurité WebSocket du suivi

## Connexion

Ouvrir `/ws/suivi?executionId=<id>` après la connexion HTTP. Le navigateur transmet
le cookie de session et l'origine de la page lors du handshake. Utiliser `wss://`
avec un déploiement HTTPS. Le proxy Vite relaie déjà `/ws`.

L'origine doit correspondre exactement à la liste `cardioview.suivi.allowed-origins`
(`CARDIOVIEW_SUIVI_ALLOWED_ORIGINS`, valeurs séparées par des virgules).
En profil `dev`, la liste par défaut accepte `http://localhost` et
`http://127.0.0.1` sur 5173 et 5188. Pour les autres profils, définir la liste
explicitement. Une origine absente ou interdite reçoit HTTP 403. Le handshake
renvoie 401 sans session authentifiée, 400 pour un identifiant d'exécution
invalide, et 403 si le rôle, l'exécution ou sa séance ne permettent pas l'accès.
Une exécution inexistante et une exécution appartenant à un autre opérateur
ont le même statut.

## Messages et contrôles

- Attendre le message `SUBSCRIBED` avec `executionId` avant le démarrage par REST.
- Chaque message `POINT` contient `executionId`, `source` (`IMPORTED` ou
  `SIMULATED`), `position` (nombre de points parcourus), `etat`, `index`
  (indice d'origine), `elapsedSeconds` et `bpm`. Un point porte l'état
  `FINISHED` si son échéance coïncide avec la fin de l'exécution. Si la
  simulation se termine entre deux échéances de mesure, son état final se
  lit par REST. Un point est proposé à la diffusion après la validation
  de sa progression en base. Les mesures CSV restent inchangées et les points
  artificiels sont diffusés depuis le générateur existant.
- Le serveur vérifie la session HTTP, le compte actif, le rôle Opérateur de suivi
  et la propriété de l'exécution et de la séance avant les envois. Il effectue
  aussi ces vérifications périodiquement sur les connexions inactives.
- Après invalidation de la session ou retrait des droits, la connexion ferme
  avec le code 1008. Un message applicatif entrant ferme également avec 1008.
  Le trafic WebSocket ne prolonge pas la session HTTP.
- Les commandes restent sur les routes REST existantes, avec leur jeton CSRF.
  La file de diffusion est bornée. Une connexion affectée par une saturation
  est fermée avec 1013.

La reprise avec rattrapage des points après une coupure relève de C3-25.
L'entrée des mesures IoT et le client React WebSocket relèvent de C3-22 et
C3-24 respectivement.

## Tests

Exécuter `./scripts/Test-SqlVerification.ps1 -IncludePilotage`. Ce mode crée
un PostgreSQL jetable sur 55438 et une base dédiée aux tests C3-23.
Les tests ouvrent des connexions WebSocket réelles sur un serveur HTTP de test
lié à l'interface locale. Ils vérifient les refus de handshake, la séparation
des deux sources et des exécutions, le maintien de CSRF en REST et les
fermetures après déconnexion, expiration, révocation, désactivation ou
changement de propriétaire.
