@echo off
rem Lanceur Windows : le gradle-wrapper.jar officiel n'est pas fourni avec le projet.
rem Installez Gradle 8.7, puis lancez une fois "gradle wrapper" dans ce dossier pour générer les fichiers officiels.
if exist "%~dp0gradle\wrapper\gradle-wrapper.jar" (
    java -Dorg.gradle.appname=gradlew -classpath "%~dp0gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
    exit /b %errorlevel%
)
where gradle >nul 2>nul
if errorlevel 1 (
    echo Gradle introuvable. Installez Gradle 8.7 puis lancez : gradle wrapper
    exit /b 1
)
gradle %*
