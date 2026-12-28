#!/bin/bash
# IPMIdroid bauen: ./build.sh (Release-APK), ./build.sh debug, ./build.sh install (Release bauen + per adb installieren)
# Braucht das Android-SDK (ANDROID_HOME, sonst ~/android-sdk) und ein JDK (org.gradle.java.home in ~/.gradle/gradle.properties).
set -e; cd "$(dirname "$0")"; export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Djava.net.preferIPv6Addresses=system}"
case "$1" in
  debug) ./gradlew --no-daemon :app:assembleDebug; ls -la app/build/outputs/apk/debug/*.apk ;;
  install) ./gradlew --no-daemon :app:assembleRelease; ${ADB:-adb} install -r app/build/outputs/apk/release/app-release.apk ;;
  *) ./gradlew --no-daemon :app:assembleRelease; ls -la app/build/outputs/apk/release/*.apk ;;
esac
