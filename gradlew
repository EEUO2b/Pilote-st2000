#!/bin/sh
#
# Lanceur Gradle du projet Pilote ST2000.
#
# Le gradle-wrapper.jar officiel n'est pas fourni avec le projet. Ce script le remplace :
#  1. si gradle/wrapper/gradle-wrapper.jar existe (par exemple après `gradle wrapper`), il l'utilise ;
#  2. sinon il télécharge la distribution Gradle indiquée dans gradle/wrapper/gradle-wrapper.properties
#     (une seule fois, dans ~/.gradle/wrapper/dists/bootstrap-*) puis la lance.
# Prérequis pour le cas 2 : accès Internet, curl ou wget, et unzip.

APP_HOME=$(cd "$(dirname "$0")" && pwd -P) || exit 1
PROPS="$APP_HOME/gradle/wrapper/gradle-wrapper.properties"
JAR="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"

if [ -f "$JAR" ]; then
    exec java -Dorg.gradle.appname=gradlew -classpath "$JAR" org.gradle.wrapper.GradleWrapperMain "$@"
fi

if [ ! -f "$PROPS" ]; then
    echo "gradlew : $PROPS introuvable." >&2
    exit 1
fi

URL=$(sed -n 's/^distributionUrl=//p' "$PROPS" | tr -d '\\\r')
if [ -z "$URL" ]; then
    echo "gradlew : distributionUrl absent de $PROPS." >&2
    exit 1
fi

NAME=$(basename "$URL" .zip)          # ex. gradle-8.7-bin
FOLDER=${NAME%-bin}                   # ex. gradle-8.7
FOLDER=${FOLDER%-all}
DEST="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/bootstrap-$NAME"

if [ ! -x "$DEST/$FOLDER/bin/gradle" ]; then
    mkdir -p "$DEST" || exit 1
    ZIP="$DEST/$NAME.zip"
    echo "gradlew : téléchargement de $URL"
    if command -v curl >/dev/null 2>&1; then
        curl -fL "$URL" -o "$ZIP" || { echo "gradlew : téléchargement impossible." >&2; rm -f "$ZIP"; exit 1; }
    elif command -v wget >/dev/null 2>&1; then
        wget -O "$ZIP" "$URL" || { echo "gradlew : téléchargement impossible." >&2; rm -f "$ZIP"; exit 1; }
    else
        echo "gradlew : curl ou wget est nécessaire pour télécharger Gradle." >&2
        exit 1
    fi
    if ! command -v unzip >/dev/null 2>&1; then
        echo "gradlew : unzip est nécessaire pour installer Gradle." >&2
        exit 1
    fi
    unzip -q -o "$ZIP" -d "$DEST" || { echo "gradlew : archive Gradle illisible." >&2; exit 1; }
    rm -f "$ZIP"
    chmod +x "$DEST/$FOLDER/bin/gradle" 2>/dev/null
fi

exec "$DEST/$FOLDER/bin/gradle" "$@"
