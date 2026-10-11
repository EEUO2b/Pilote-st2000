# Pilote ST2000

Application Android de pilotage d'un pilote automatique Raymarine ST2000 via une passerelle
NMEA/SeaTalk (TCP ou UDP), avec synchronisation vers la montre Garmin (appli Connect IQ
« PiloteWatch », projet séparé).

## Contenu du dépôt

- `PilotST2000/` : code source complet (v1.7).
- `PilotST2000_v1.6.zip` : archive de la v1.6 (avant le mode démo). La clé de signature
  `release-key.jks` n'est pas dans l'arborescence (fichier binaire) : la récupérer depuis
  l'archive si besoin.

## Mode démo (nouveau en v1.7)

Réglages → Configuration → Mode démo : simule une passerelle complète (pilote, GPS, vent,
température de l'eau) sans bateau. Les trames sont injectées comme celles d'une vraie
passerelle, donc tout le reste fonctionne à l'identique — y compris le pont vers la montre
Garmin, qui reçoit l'état simulé et dont les commandes agissent dessus. Idéal pour tester
à terre. Rien n'est envoyé sur le bus SeaTalk tant que le mode démo est actif.

## Compiler

Ouvrir `PilotST2000/` dans Android Studio (JDK 17), ou `./gradlew assembleRelease`.
La signature release lit `keystore.properties` (voir `keystore.properties.example`) et
`release-key.jks`. Sans eux, l'APK est signé avec la clé de debug.
