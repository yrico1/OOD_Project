#!/bin/sh
set -eu
cd "$(dirname "$0")"
case "${1:-demo}" in
  demo) main=LibraryDemo ;;
  test) main=LibraryEndToEndTest ;;
  *) echo "Usage: ./run.sh [demo|test]" >&2; exit 2 ;;
esac
build=$(mktemp -d)
trap 'rm -rf "$build"' EXIT
if command -v javac >/dev/null 2>&1; then
  javac --release 17 -d "$build" src/*.java
else
  java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -Xlint:-options -d "$build" src/*.java
fi
java -cp "$build" "$main"
