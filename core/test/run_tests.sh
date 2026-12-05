#!/bin/sh
# Builds the porter on a desktop JVM and checks it: sh core/test/run_tests.sh [--print]
set -e
cd "$(dirname "$0")/../.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -nowarn -encoding UTF-8 -d "$out" $(find core/src core/test -name '*.java')
java -cp "$out" io.github.klark231.mhrport.core.Tests "$@"
