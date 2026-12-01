#!/bin/bash
# Does Model L + the All Net learn an operating system's maths? Builds the test against the eyes app's own engine (unchanged) and runs it
# on a shell history. Only command names and line shapes are used; nothing about them is printed or saved.
#   bash run.sh [history (default ~/.zsh_history)] [rehearsals 24] [teacher wrong share 0] [out name]
set -e
cd "$(dirname "$0")"
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home}
EYES=../../work-eyes/app/src/ai/modell/eyes
mkdir -p cls out
"$JAVA_HOME/bin/javac" -nowarn -d cls $EYES/AllNet.java $EYES/AnTables.java $EYES/Dna.java $EYES/Eyes.java $EYES/ModelL.java OsLearn.java
"$JAVA_HOME/bin/java" -Xmx8g -cp cls ai.modell.eyes.OsLearn "${1:-$HOME/.zsh_history}" ../../work-eyes/app/assets/modell.bin "out/${4:-clean}.json" "${2:-24}" "${3:-0}"
