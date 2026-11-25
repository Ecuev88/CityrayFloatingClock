#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
APP=../../app/src/main/java/ru/ecuev/cityrayfloatingclock
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -d "$OUT" $(find stubs -name '*.java') "$APP"/{ClockMediaEngine,ClockMediaListener,OneOsMedia,NativeMediaLink,MediaPortLog}.java
java -cp "$OUT" ru.ecuev.cityrayfloatingclock.MediaLifecycleChecks
