#!/bin/bash
# Builds vdos.app (SwiftUI, Liquid Glass), the brain (Java: Model L + All Nets from the eyes engine) and writes the app's config.
set -e
cd "$(dirname "$0")"
HERE=$(pwd); AIML=$(cd ../../.. && pwd)
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home}
APP=build/vdos.app
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources" build/cls
"$JAVA_HOME/bin/javac" -nowarn -d build/cls ../../work-eyes/app/src/ai/modell/eyes/{AllNet,AnTables,Dna,Eyes,ModelL}.java brain/Brain.java
swiftc -swift-version 5 -O -parse-as-library -target arm64-apple-macosx26.0 Sources/App.swift Sources/Listener.swift Sources/Views.swift Sources/Badge.swift Sources/Morph.swift Sources/Simple.swift -o "$APP/Contents/MacOS/vdos"
swiftc -swift-version 5 -O contacts/contacts.swift -o "$APP/Contents/MacOS/vdos-contacts"
cp Info.plist "$APP/Contents/Info.plist"
# vdos's Finder extension: "Send with vdos (say who)" in Finder's right-click menu (it only hands the files' paths to vdos)
EXT="$APP/Contents/PlugIns/vdosFinder.appex"
mkdir -p "$EXT/Contents/MacOS"
swiftc -swift-version 5 -O -parse-as-library -application-extension -module-name vdosFinder -target arm64-apple-macosx26.0 finder/FinderSync.swift \
  -Xlinker -e -Xlinker _NSExtensionMain -framework FinderSync -o "$EXT/Contents/MacOS/vdosFinder"
cp finder/Info.plist "$EXT/Contents/Info.plist"
cat > "$APP/Contents/Resources/config.json" <<JSON
{"java": "$JAVA_HOME/bin/java", "cls": "$HERE/build/cls", "modell": "$AIML/lab/work-eyes/app/assets/modell.bin",
 "embed": "/opt/homebrew/bin/python3 $HERE/embed/embed_minilm.py", "book": "$HERE/commands.json", "root": "$AIML", "teacher": "$HERE/teacher/teacher.py",
 "contacts": "$HERE/$APP/Contents/MacOS/vdos-contacts",
 "mappy": "/opt/homebrew/bin/python3", "mapserve": "$AIML/lab/work-vdos/laptop/serve.py"}
JSON
# Sign with "vdos local signing" (made once by ./sign-setup.sh) so macOS keeps vdos's permissions across rebuilds: its requirement is
# "identifier ai.modell.vdos and this certificate", not this build's hash. codesign only finds an identity in a keychain on the search
# list, so the small vdos keychain is put on the list for the two signatures and the list is put back as it was. Ad-hoc if not set up.
KC="$HOME/.vdos/signing.keychain-db"; PW="$HOME/.vdos/signing.pass"
if [ -f "$KC" ] && [ -f "$PW" ] && security unlock-keychain -p "$(cat "$PW")" "$KC" 2>/dev/null; then
  ORIG=()
  while IFS= read -r k; do k="${k#"${k%%[![:space:]]*}"}"; k="${k#\"}"; k="${k%\"}"; [ -n "$k" ] && ORIG+=("$k"); done < <(security list-keychains -d user)
  restore() { security list-keychains -d user -s "${ORIG[@]}"; }
  trap restore EXIT
  security list-keychains -d user -s "${ORIG[@]}" "$KC"
  codesign --force --sign "vdos local signing" --entitlements finder/finder.entitlements "$EXT"
  codesign --force --sign "vdos local signing" "$APP/Contents/MacOS/vdos-contacts"
  codesign --force --sign "vdos local signing" "$APP"
  restore; trap - EXIT
else
  echo "note: signed ad-hoc; run ./sign-setup.sh once so macOS keeps vdos's permissions across rebuilds"
  codesign --force --sign - --entitlements finder/finder.entitlements "$EXT"
  codesign --force --sign - "$APP"
fi
echo "built $HERE/$APP"
