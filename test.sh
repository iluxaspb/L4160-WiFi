#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
classes=$(mktemp -d build/test.XXXXXX)
trap 'rm -rf -- "$classes"' EXIT
javac --release 8 -Xlint:-options -encoding UTF-8 -d "$classes" src/core/*.java tests/*.java
java -Dsim.root="$classes" -cp "$classes" local.l4160.Checks
java -cp "$classes" local.l4160.WsdChecks
