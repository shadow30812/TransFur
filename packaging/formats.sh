#!/usr/bin/env bash
# Package an existing portable tarball without installing anything.
set -euo pipefail
id=app.transfur.TransFur
arch=$(uname -m)
out=${TRANSFUR_DIST_DIR:-"$PWD/desktop/build/distributions"}
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
tar -C "$stage" -xzf "$out/TransFur-$arch.tar.gz"
app="$stage/TransFur"
chmod -R go-w "$app"
if [[ ${1:-all} != flatpak ]]; then
    : "${APPIMAGETOOL:?Path to verified appimagetool}"
    : "${APPIMAGE_RUNTIME:?Path to verified Type 2 runtime}"
    dir="$stage/TransFur.AppDir"
    mkdir -p "$dir"
    cp -R "$app" "$dir/usr"
    cp "packaging/$id.desktop" "$dir/"
    cp "$app/transfur.png" "$dir/$id.png"
    cat > "$dir/AppRun" <<'RUN'
#!/bin/sh
exec "$APPDIR/usr/TransFur" "$@"
RUN
    chmod +x "$dir/AppRun"
    ARCH="$arch" "$APPIMAGETOOL" --appimage-extract-and-run --runtime-file "$APPIMAGE_RUNTIME" \
        "$dir" "$out/TransFur-$arch.AppImage"
fi
if [[ ${1:-all} != appimage ]]; then
    branch=${FLATPAK_BRANCH:-26.08}
    runtime=org.freedesktop.Platform
    dir="$stage/flatpak"
    flatpak build-init "$dir" "$id" "$runtime" "$runtime" "$branch"
    cp -R "$app" "$dir/files/transfur"
    mkdir -p "$dir/files/bin" "$dir/files/share/applications" "$dir/files/share/icons/hicolor/256x256/apps"
    printf '#!/bin/sh\nexec /app/transfur/TransFur "$@"\n' > "$dir/files/bin/TransFur"
    chmod +x "$dir/files/bin/TransFur"
    cp "packaging/$id.desktop" "$dir/files/share/applications/"
    cp "$app/transfur.png" "$dir/files/share/icons/hicolor/256x256/apps/$id.png"
    flatpak build-finish --command=TransFur --socket=x11 --share=ipc --share=network \
        --filesystem=xdg-download:ro --filesystem=xdg-documents:ro --filesystem=~/.transfur:create \
        --system-talk-name=org.bluez "$dir"
    flatpak build-export "$stage/repo" "$dir" dev
    flatpak build-bundle "$stage/repo" "$out/TransFur-$arch.flatpak" "$id" dev
fi
