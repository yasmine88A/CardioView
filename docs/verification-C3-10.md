# C3-10 — Génération cadencée dans le simulateur IoT

## Contrat de génération

`BpmGenerator.generate` reçoit les identifiants positifs de la séance et de l’exécution, une configuration et un consommateur. Il transmet les points dans l’ordre et renvoie une étape asynchrone qui signale la fin ou l’échec. Chaque point porte les deux identifiants, un index à partir de 0, le temps écoulé en secondes, le BPM décimal et la provenance `SIMULATED`.

- La durée et l’intervalle sont des entiers strictement positifs en secondes. Le scénario est obligatoire, le BPM initial strictement positif et la graine un entier signé de 64 bits facultatif.
- Le premier point est à `t = intervalle`, puis aux multiples de l’intervalle jusqu’à la durée incluse. Le nombre de points est la partie entière de `durée / intervalle`. Un intervalle supérieur à la durée donne zéro point.
- La fin intervient à l’échéance de la durée, après livraison du dernier point si celui-ci tombe sur cette échéance. Une erreur du consommateur ou un refus d’ordonnancement interrompt la génération et signale un échec.
- Le planificateur utilise une horloge monotone et calcule chaque échéance depuis le début de la génération. Un retard d’ordonnancement peut décaler des livraisons ou rapprocher deux rappels, dont les temps écoulés gardent leur valeur prévue. Le consommateur doit rendre la main rapidement.
- Chaque exécution possède son propre état et son propre générateur pseudo-aléatoire. Les mêmes paramètres, graine incluse, donnent la même séquence de temps écoulés et de BPM. Sans graine, chaque exécution initialise son générateur indépendamment.

Le BPM initial sert de référence à `t = 0`. Pour `STABLE`, chaque point varie autour de cette référence avec un écart indépendant de −2 % à +2 %, par pas de 0,01 point de pourcentage. Pour `HAUSSE` et `BAISSE`, l’amplitude est choisie une fois pour atteindre un écart de 5 % à 15 % à la fin théorique. Le BPM varie linéairement avec le temps écoulé, dans le sens du scénario. Si la durée tombe entre deux points, la dernière valeur correspond à la dernière échéance complète. Ces règles produisent des données artificielles pour les essais de CardioView.

## Vérification automatisée

Le 7 décembre 2026, la commande `mvn -B -o -pl iot-simulator test` sous Java 21 a terminé avec **28 tests réussis**, 0 échec, 0 erreur et 0 test ignoré. Le journal de la compilation réussie inclut 26 cas de `BpmGeneratorTest` (horloge virtuelle) et les deux tests existants de `BootstrapTest` (santé Spring et accès aux commandes fermé).

Extrait des valeurs émises dans le test des trois scénarios, avec un BPM initial de 78, une graine de 42, une durée de 8 s et un intervalle de 2 s. L’origine de chaque point est `SIMULATED`.

| Index | Temps écoulé | STABLE | HAUSSE | BAISSE |
| ---: | ---: | ---: | ---: | ---: |
| 0 | 2 s | 78,5928 | 79,1427 | 76,8573 |
| 1 | 4 s | 76,8066 | 80,2854 | 75,7146 |
| 2 | 6 s | 79,2636 | 81,4281 | 74,5719 |
| 3 | 8 s | 77,6802 | 82,5708 | 73,4292 |

La suite s’exécute dans le seul module IoT. Les instances PostgreSQL 55432, 55434 et 55439 n’ont été ni contactées ni démarrées pendant C3-10.

## Suite prévue par le guide

C3-11 devra relier le générateur à une exécution autorisée, réutiliser les transitions et positions vérifiées par le backend, et coordonner l’arrêt, la pause, la reprise et la fin normale. La reprise devra préserver le prochain index et la séquence pseudo-aléatoire. Les tests devront couvrir les commandes répétées et les courses entre une commande et un point planifié.

L’écriture des points simulés reste à spécifier à l’étape de persistance. La migration V2 impose actuellement `mesure.csv_line_number NOT NULL` avec une valeur supérieure ou égale à 2 pour les lignes importées. La persistance des points artificiels devra pouvoir représenter l’absence de ligne CSV et conserver la provenance sans valeur fictive.
