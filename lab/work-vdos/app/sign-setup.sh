#!/bin/bash
# One time: makes "vdos local signing", a code-signing certificate that exists only on this Mac, in its own small keychain
# (~/.vdos/signing.keychain-db; its random password in ~/.vdos/signing.pass, readable only by you). build.sh signs vdos.app with it,
# so macOS keeps vdos's permissions (microphone, speech, Automation, Accessibility, Contacts) across rebuilds: macOS remembers an
# app by its signature, and an ad-hoc signature changes with every build. The login keychain and the trust settings are not touched.
set -e
ID="vdos local signing"; KC="$HOME/.vdos/signing.keychain-db"; PW="$HOME/.vdos/signing.pass"
if [ -f "$KC" ] && [ -f "$PW" ] && security find-identity -p codesigning "$KC" 2>/dev/null | grep -q "\"$ID\""; then
  echo "already set up: $ID in $KC"; exit 0
fi
umask 077
mkdir -p "$HOME/.vdos"
[ -s "$PW" ] || { LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 32 > "$PW"; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
cat > "$T/req.cnf" <<'CNF'
[req]
distinguished_name = dn
x509_extensions = ext
prompt = no
[dn]
CN = vdos local signing
[ext]
basicConstraints = critical, CA:false
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, codeSigning
subjectKeyIdentifier = hash
CNF
/usr/bin/openssl req -x509 -newkey rsa:2048 -sha256 -days 3650 -nodes -keyout "$T/key.pem" -out "$T/cert.pem" -config "$T/req.cnf" 2>/dev/null
P12=$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 24)
/usr/bin/openssl pkcs12 -export -inkey "$T/key.pem" -in "$T/cert.pem" -name "$ID" -out "$T/id.p12" -passout "pass:$P12"
[ -f "$KC" ] || security create-keychain -p "$(cat "$PW")" "$KC"
security set-keychain-settings "$KC"                       # no auto-lock; build.sh unlocks it anyway
security unlock-keychain -p "$(cat "$PW")" "$KC"
security import "$T/id.p12" -k "$KC" -P "$P12" -T /usr/bin/codesign >/dev/null
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$(cat "$PW")" "$KC" >/dev/null
echo "made: $ID in $KC"
