#!/bin/bash
# Compiliert alle Quellen aus src/ nach bin/
cd "$(dirname "$0")" || exit 1
mkdir -p bin
rm -f bin/*.class
javac -encoding UTF-8 -d bin src/*.java && echo "Build erfolgreich: bin/"
