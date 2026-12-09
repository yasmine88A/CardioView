# CardioView Développement sous Windows

Le lanceur [CardioView-Development.ps1](../scripts/CardioView-Development.ps1) démarre PostgreSQL, Spring Boot, le simulateur IoT et React. Il attend le statut `UP` de la liaison IoT authentifiée avant d’ouvrir l’application.

## Démarrer et arrêter

Prérequis Windows PowerShell 5.1, JDK 21, Maven, Node.js et Docker Desktop avec le contexte Linux `desktop-linux`. Les commandes s’exécutent depuis la racine du dépôt.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\CardioView-Development.ps1 -Action Start
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\CardioView-Development.ps1 -Action Stop
```

Le lanceur utilise PostgreSQL **55442**, Spring Boot **18093**, IoT **18094** et React **5188** sur `127.0.0.1`. Un premier démarrage crée un volume PostgreSQL dédié. Les démarrages suivants réutilisent le conteneur identifié par le manifeste local. L’arrêt cible les processus enregistrés et ce conteneur, en conservant son volume. La base neuve attend un compte CardioView provisionné avec l’outil d’administration habituel, ciblé explicitement sur cette base de développement.

Pour créer les raccourcis, configurez chaque cible avec la commande correspondante ci-dessus et remplacez le chemin relatif après `-File` par le chemin absolu du script entre guillemets. L’option `-Shortcut` garde le terminal ouvert si la commande échoue. Le lancement ouvre Brave lorsqu’il est installé à l’emplacement utilisateur habituel, sinon le navigateur par défaut. `-NoBrowser` permet de vérifier le démarrage dans un terminal.

## Configuration locale

Le répertoire d’état par défaut est `%LOCALAPPDATA%\CardioView-Developpement`. Il contient le manifeste du conteneur, les identifiants de processus, les journaux, les sorties de build et les secrets chiffrés par Windows pour l’utilisateur courant. Le lanceur réutilise le manifeste et les secrets du lanceur local précédent lorsqu’ils sont déjà présents. Pour migrer depuis un lanceur antérieur qui tournait sans simulateur, arrêtez ses services avec son raccourci d’arrêt avant de basculer sur le script versionné. Le dépôt contient le code du lanceur. Chaque poste crée ses propres raccourcis.

Pour vérifier le lancement dans une seconde instance, passez un `-StateDirectory` distinct et quatre ports libres avec `-PostgresPort`, `-BackendPort`, `-IotPort` et `-FrontendPort`. Utilisez le même répertoire et les mêmes ports pour son arrêt. Le groupe de santé `/actuator/health/iot` indique l’état de la connexion du simulateur. Les détails d’une indisponibilité se trouvent dans les journaux privés du lanceur.
