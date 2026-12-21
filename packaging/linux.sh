#!/usr/bin/env bash
# Run from the repository root with a complete JDK 17.
set -euo pipefail
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17 directory}"
if [[ "${1:-}" != --built ]]; then
    ./gradlew -PdesktopOnly :core:test :desktop:test :desktop:installDist
fi
out=${TRANSFUR_DIST_DIR:-"$PWD/desktop/build/distributions"}
mkdir -p "$out"
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
app="$stage/TransFur"
mkdir -p "$app"
cp -R desktop/build/install/desktop/lib "$app/lib"
cp LICENSE README.md desktop/src/main/resources/transfur.png "$app/"
"$JAVA_HOME/bin/jlink" --add-modules java.desktop,java.naming,java.management,jdk.crypto.ec,jdk.unsupported,jdk.charsets,jdk.localedata \
    --strip-debug --no-header-files --no-man-pages --compress=2 --output "$app/runtime"
test -x "$app/runtime/bin/keytool"
cat > "$app/TransFur" <<'LAUNCH'
#!/bin/sh
set -eu
base=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
exec "$base/runtime/bin/java" -cp "$base/lib/*" app.transfur.Desktop "$@"
LAUNCH
chmod +x "$app/TransFur"
# Windows-mounted worktrees may not preserve Unix executable bits.
archive="$out/TransFur-$(uname -m).tar.gz"
tar --sort=name --mtime="@${SOURCE_DATE_EPOCH:-0}" --owner=0 --group=0 --numeric-owner -C "$stage" -czf "$archive" TransFur
echo "Bundle: $archive"
