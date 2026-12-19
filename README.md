# Pilote ST2000

[![Build & Release APK](https://github.com/EEUO2b/Pilote-st2000/actions/workflows/build.yml/badge.svg)](https://github.com/EEUO2b/Pilote-st2000/actions/workflows/build.yml)

Application Android de pilotage d'un pilote automatique Raymarine ST2000 via une passerelle
NMEA/SeaTalk (TCP ou UDP), avec synchronisation vers la montre Garmin (appli Connect IQ
« PiloteWatch », projet séparé).

## Contenu du dépôt

- Arborescence Gradle du projet (v1.8) : `app/`, `gradle/`, `settings.gradle.kts`…
- `PilotST2000_v1.6.zip` : archive de la v1.6 (avant le mode démo). La clé de signature
  `release-key.jks` n'est pas dans l'arborescence (fichier binaire) : elle reste dans
  cette archive, d'où l'extrait aussi la compilation CI si nécessaire.

## Mode démo (nouveau en v1.7)

Réglages → Développeur → Mode démo : simule une passerelle complète (pilote, GPS, vent,
température de l'eau) sans bateau. Les trames sont injectées comme celles d'une vraie
passerelle, donc tout le reste fonctionne à l'identique — y compris le pont vers la montre
Garmin, qui reçoit l'état simulé et dont les commandes agissent dessus. Idéal pour tester
à terre. Rien n'est envoyé sur le bus SeaTalk tant que le mode démo est actif.

## Piloter un Raymarine ACU-200 (NMEA 2000 / SeaTalkNG)

Réglages → Configuration → « Activer le NMEA 2000 / SeaTalkNG » : toute la liaison passe en
binaire NMEA 2000 (SeaTalkNG), le protocole d'un Raymarine Evolution (ACU-200), qui ne comprend
pas le SeaTalk1. Les commandes du pilote partent en PGN 126208 « ISO Command » (voir
`Nmea2000.kt`), et en réception l'appli lit des trames CAN brutes de 12 octets — fast-packet
réassemblés. Sont décodés : PGN 127250 (cap), 130306 (vent), 128259 (vitesse sur l'eau), plus le
**retour d'état du pilote Raymarine** d'après les définitions canboat (captures réelles EV-1/ACU) :
65379 (mode Auto/Standby/Wind/Track), 65359 (cap compas du pilote), 65360 (cap visé), 127245
(barre) et 126720 (datagrammes SeaTalk1 encapsulés, dont 0x84). La passerelle doit relayer les
trames N2K brutes dans les deux sens (mode raw). En mode N2K, l'envoi libre du journal des trames
attente une charge utile PGN 126208 en hex (ex. `01 86 11 07 F8`).

Toujours dans Configuration, la section **« Bateau (envoyé à l'ACU-200) »** règle le **type de coque**
et le **type de barre** : mémorisés et envoyés à l'ACU-200 en commandes de configuration (PGN 126720,
id 0x6C, commandes 22 et 23 — valeurs canboat pour la coque, codes drive à valider sur le bateau) quand
le mode NMEA 2000 est actif.

## Fonctions expérimentales

- **Boutons de virement** (Réglages → Développeur) : ajoute « Vir. gauche » et « Vir. droite »
  à l'écran principal — virement de bord de 90° identique à celui déclenché depuis la montre
  Garmin (neuf envois de ±10°), avec demande de confirmation avant d'agir. Fonctionne aussi
  en mode démo.
- Vent en balayage et mode permanent : voir l'écran Développeur.

## Compilation automatique (GitHub Actions)

À chaque push sur `main`, le workflow `.github/workflows/build.yml` exécute les tests
unitaires, compile les APK (debug + release) et les attache à la release « latest »
(onglet Releases du dépôt).

Sans configuration, l'APK release est signé avec la clé de debug : il faut alors
désinstaller l'ancienne version avant de l'installer.

Pour un APK signé avec la clé réelle (installable en mise à jour par-dessus la v1.6) :

1. Settings → Secrets and variables → Actions → New repository secret
2. Ajouter `STORE_PASSWORD` (mot de passe du keystore) et, s'il diffère,
   `KEY_PASSWORD` (mot de passe de la clé).

La clé `release-key.jks` est extraite automatiquement de l'archive v1.6 présente dans le
dépôt ; les mots de passe ne quittent jamais le dépôt.

## Compiler localement

Ouvrir le projet dans Android Studio (JDK 17), ou `gradle assembleRelease`
(Gradle 8.7 ; le jar du wrapper n'est pas versionné). La signature release lit
`keystore.properties` (voir `keystore.properties.example`) et `release-key.jks`.
Sans eux, l'APK est signé avec la clé de debug.
