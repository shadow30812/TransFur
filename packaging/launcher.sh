#!/usr/bin/env bash
# Install once per checkout. Future rebuilds update the local copy after verification.
set -euo pipefail
[[ $# == 2 && ( $1 == install || $1 == update ) ]] || {
    echo "Usage: bash packaging/launcher.sh install BUILD_DIRECTORY" >&2
    exit 2
}
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)
data=${XDG_DATA_HOME:-"$HOME/.local/share"}
store="$data/transfur-appimage"
apps="$data/applications"
entry="$apps/app.transfur.TransFur.AppImage.desktop"
name="TransFur-$(uname -m).AppImage"
if [[ $1 == update ]]; then
    # Other checkouts and users who never opted in keep build-only behaviour.
    [[ -f $entry && -f $store/checkout && $(<"$store/checkout") == "$root" ]] || exit 0
elif [[ -e $entry ]] && ! grep -qx 'X-TransFur-Managed=true' "$entry"; then
    echo "Refusing to replace an unrelated launcher: $entry" >&2
    exit 1
fi

expected=$(awk -v file="$name" '$2 == file {print $1}' "$2/SHA256SUMS")
[[ $expected =~ ^[0-9a-f]{64}$ ]] || { echo "Missing checksum for $name" >&2; exit 1; }
mkdir -p "$apps" "$store"
stage=$(mktemp -d "$store/.update.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
install -m 755 "$2/$name" "$stage/TransFur.AppImage"
(cd "$stage" && printf '%s  TransFur.AppImage\n' "$expected" | sha256sum --check -)
install -m 644 "$root/desktop/src/main/resources/transfur.png" "$stage/transfur.png"
printf '%s\n' "$root" > "$stage/checkout"

if [[ $1 == install ]]; then
    executable="$store/TransFur.AppImage"
    [[ $executable =~ ^[[:alnum:]_./-]+$ ]] || executable="\"$executable\""
    desktop-file-install --dir="$stage" --set-key=Exec --set-value="$executable" \
        --set-key=Icon --set-value="$store/transfur.png" \
        --set-key=X-TransFur-Managed --set-value=true "$root/packaging/app.transfur.TransFur.desktop"
fi

# Rename on the same filesystem so an interrupted copy never becomes the launch target.
mv -fT "$stage/TransFur.AppImage" "$store/TransFur.AppImage"
mv -fT "$stage/transfur.png" "$store/transfur.png"
mv -fT "$stage/checkout" "$store/checkout"
if [[ $1 == install ]]; then
    mv -fT "$stage/app.transfur.TransFur.desktop" "$entry"
    update-desktop-database "$apps"
fi
printf 'GNOME launcher now uses %s/%s\n' "$2" "$name"
