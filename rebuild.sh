#!/usr/bin/env bash
# Build from the current working tree, including uncommitted edits.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

usage() {
    echo "Usage: ./rebuild.sh [all|android|linux]"
    echo "Default: test and build the debug APK, AppImage, Flatpak and portable archive."
    echo "Each run creates a new directory under build/local-tests/."
}
fail() { printf 'TransFur: %s\n' "$*" >&2; exit 1; }

target=${1:-all}
(( $# <= 1 )) || { usage >&2; exit 2; }
case "$target" in
    all|android|linux) ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
esac

tools=${TRANSFUR_TOOLS:-"$HOME/.local/share/transfur-build"}
if [[ -z ${JAVA_HOME:-} && -x "$tools/jdk/bin/javac" ]]; then
    export JAVA_HOME="$tools/jdk"
elif [[ -z ${JAVA_HOME:-} ]] && command -v javac >/dev/null; then
    export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
fi
[[ -x "${JAVA_HOME:-}/bin/javac" ]] || fail 'Set JAVA_HOME to a JDK 17 installation.'
export PATH="$JAVA_HOME/bin:$PATH"
tasks=(:core:test)
if [[ $target != linux ]]; then
    export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-"$tools/sdk"}}
    [[ -f "$ANDROID_HOME/platforms/android-35/android.jar" ]] || fail 'Set ANDROID_HOME to an SDK with Android platform 35.'
    signer="$ANDROID_HOME/build-tools/35.0.0/apksigner"
    [[ -x $signer ]] || fail 'Install Android SDK build tools 35.0.0.'
    tasks+=(:android:assembleDebug :android:assembleDebugAndroidTest :android:lintDebug)
else
    tasks+=(-PdesktopOnly)
fi
if [[ $target != android ]]; then
    export APPIMAGETOOL=${APPIMAGETOOL:-"$tools/appimagetool"}
    export APPIMAGE_RUNTIME=${APPIMAGE_RUNTIME:-"$tools/type2-runtime"}
    [[ -x $APPIMAGETOOL && -s $APPIMAGE_RUNTIME ]] || fail 'Set APPIMAGETOOL and APPIMAGE_RUNTIME or choose android.'
    flatpak info "org.freedesktop.Platform//${FLATPAK_BRANCH:-26.08}" >/dev/null ||
        fail 'Install the Freedesktop Platform runtime or set FLATPAK_BRANCH to an installed version.'
    tasks+=(:desktop:test :desktop:largeTransferTest :desktop:installDist)
fi

mkdir -p build/local-tests
exec 9>build/rebuild.lock
flock -n 9 || fail 'Another rebuild is running.'
./gradlew --max-workers=3 "${tasks[@]}"
files=()
if [[ $target != linux ]]; then
    apk=android/build/outputs/apk/debug/android-debug.apk
    "$signer" verify "$apk"
    files+=(TransFur-debug.apk)
fi
if [[ $target != android ]]; then
    export TRANSFUR_DIST_DIR
    TRANSFUR_DIST_DIR=$(mktemp -d "$PWD/build/.packages.XXXXXXXX")
    trap 'rm -rf -- "$TRANSFUR_DIST_DIR"' EXIT
    bash packaging/linux.sh --built
    bash packaging/formats.sh
    for ext in AppImage flatpak tar.gz; do
        file="TransFur-$(uname -m).$ext"
        [[ -s "$TRANSFUR_DIST_DIR/$file" ]] || fail "Missing $file"
        files+=("$file")
    done
fi

revision=$(git rev-parse --short HEAD 2>/dev/null || echo local)
if [[ -n $(git status --porcelain 2>/dev/null) ]]; then revision+=-dirty; fi
out=$(mktemp -d "$PWD/build/local-tests/$revision-$(date +%Y%m%d-%H%M%S)-XXXXXX")
if [[ $target != linux ]]; then cp "$apk" "$out/TransFur-debug.apk"; fi
if [[ $target != android ]]; then cp "$TRANSFUR_DIST_DIR"/TransFur-* "$out/"; fi
cp README.md LICENSE "$out/"
(
    cd "$out"
    sha256sum "${files[@]}" > SHA256SUMS
    sha256sum --check SHA256SUMS
)
if [[ $target != android ]]; then
    bash packaging/launcher.sh update "$out"
fi
printf '\nBuild complete. Files saved in\n%s\n' "$out"
