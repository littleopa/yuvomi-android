#!/bin/sh
# Local release build in docker (image android-build:36).
# Signs if /root/.config/yuvomi-android/keystore.properties exists.
cd "$(dirname "$0")"
docker run --rm -v "$PWD":/src -w /src -v gradle-cache:/root/.gradle \
  -v /root/.config/yuvomi-android:/keys -e KEYSTORE_PROPERTIES=/keys/keystore.properties \
  android-build:36 ./gradlew --no-daemon -q :app:assembleRelease "$@"
