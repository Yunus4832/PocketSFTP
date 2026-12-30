#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'find "$work" -depth -delete' EXIT
javac --release 11 -encoding UTF-8 -d "$work" \
  android/{TemporaryPassword,ExactNames,DocumentChannel}.java tests/*.java
for test in TemporaryPasswordTest StorageTest; do
  java -ea -cp "$work" "dev.yunus.pocket.$test"
done
