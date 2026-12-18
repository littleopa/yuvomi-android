#!/bin/sh
# Local release build in docker (image android-build:36).
# Signs if ~/.config/yuvomi-android/keystore.properties exists.
cd "$(dirname "$0")"
KEYS="$HOME/.config/yuvomi-android"
if [ "$(id -u)" = 0 ]; then
  RUN_AS="-v gradle-cache:/root/.gradle"
else
  # as the user: build output stays theirs, gradle cache in ~/.cache
  mkdir -p "$HOME/.cache/yuvomi-gradle"
  RUN_AS="-u $(id -u):$(id -g) -e HOME=/tmp/h -e GRADLE_USER_HOME=/gradle -v $HOME/.cache/yuvomi-gradle:/gradle"
fi
docker run --rm -v "$PWD":/src -w /src $RUN_AS \
  -v "$KEYS":/keys -e KEYSTORE_PROPERTIES=/keys/keystore.properties \
  android-build:36 ./gradlew --no-daemon -q :app:assembleRelease "$@"
