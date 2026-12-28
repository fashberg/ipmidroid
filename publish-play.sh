#!/bin/bash
# Veröffentlicht bei Google Play (Gradle Play Publisher). Braucht play-service-account.json im Projektordner; das Dienstkonto
# braucht in der Play Console Zugriff auf IPMIdroid.
#   ./publish-play.sh --listing        Texte und Bilder (app/src/main/play/listings)
#   ./publish-play.sh --app            App-Bundle in den Track „internal“
#   ./publish-play.sh --app --release-status draft   solange die App in der Play Console noch ein Entwurf ist
set -e; cd "$(dirname "$0")"
[ -f play-service-account.json ] || { echo "play-service-account.json fehlt"; exit 1; }
case "$1" in
  --app) shift; ./gradlew :app:lintRelease :app:publishReleaseBundle "$@" ;;
  --listing) ./gradlew :app:publishReleaseListing --rerun ;;
  *) sed -n '2,6p' "$0"; exit 1 ;;
esac
