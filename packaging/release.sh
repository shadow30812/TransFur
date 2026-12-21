#!/usr/bin/env bash
# Sign only a clean, tested local checkout. Publication is deliberately separate.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ -z $(git status --porcelain) ]] || { echo 'Commit all release changes first.' >&2; exit 1; }
tools=${TRANSFUR_TOOLS:-"$HOME/.local/share/transfur-build"}
keys=${TRANSFUR_SIGNING_DIR:-"$HOME/.local/share/transfur-signing"}
export JAVA_HOME=${JAVA_HOME:-"$tools/jdk"} ANDROID_HOME=${ANDROID_HOME:-"$tools/sdk"}
export PATH="$JAVA_HOME/bin:$PATH"
export SOURCE_DATE_EPOCH=$(git log -1 --format=%ct)
signer="$ANDROID_HOME/build-tools/35.0.0/apksigner"
version=$(<VERSION)
[[ "$version" =~ ^[0-9]+\.[0-9]+(\.[0-9]+)?$ ]]
for file in password android.p12 release.pem; do
    [[ -f "$keys/$file" && $(stat -c %a "$keys/$file") == 600 ]] || exit 1
done
openssl pkey -in "$keys/release.pem" -pubout | cmp - packaging/release.pub
log=$(mktemp)
trap 'rm -f "$log"' EXIT
./rebuild.sh | tee "$log"
built=$(tail -1 "$log")
(cd "$built" && sha256sum -c SHA256SUMS)
./gradlew --max-workers=3 :android:assembleRelease :android:lintRelease
out=$(mktemp -d "$PWD/build/TransFur-v$version-XXXXXXXX")
apk="TransFur-$version.apk"
"$signer" sign --ks "$keys/android.p12" --ks-key-alias transfur --ks-pass "file:$keys/password" \
    --out "$out/$apk" android/build/outputs/apk/release/android-release-unsigned.apk
"$signer" verify --verbose --print-certs "$out/$apk"
cp "$built"/TransFur-*.{AppImage,flatpak,tar.gz} "$out/"
cp packaging/release.pub "$out/"
(
    cd "$out"
    sha256sum "$apk" TransFur-*.AppImage TransFur-*.flatpak TransFur-*.tar.gz > SHA256SUMS
    openssl pkeyutl -sign -rawin -inkey "$keys/release.pem" -in SHA256SUMS -out SHA256SUMS.sig
    openssl pkeyutl -verify -rawin -pubin -inkey release.pub -in SHA256SUMS -sigfile SHA256SUMS.sig
    sha256sum -c SHA256SUMS
)
echo "$out"
