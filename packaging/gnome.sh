#!/usr/bin/env bash
set -euo pipefail
data=${XDG_DATA_HOME:-"$HOME/.local/share"}
config=${XDG_CONFIG_HOME:-"$HOME/.config"}
app="$data/transfur-appimage/TransFur.AppImage"
entry="$data/applications/app.transfur.TransFur.AppImage.desktop"
[[ -x "$app" && -f "$entry" ]] || { echo 'Install the managed GNOME launcher first.' >&2; exit 1; }
case "${1:-}" in
    autostart)
        mkdir -p "$config/autostart"
        install -m 644 "$entry" "$config/autostart/app.transfur.TransFur.AppImage.desktop"
        ;;
    nautilus)
        mkdir -p "$data/nautilus/scripts"
        script="$data/nautilus/scripts/Send with TransFur"
        if [[ -e "$script" ]] && ! grep -qx '# TransFur managed' "$script"; then exit 1; fi
        cat >"$script" <<'SCRIPT'
#!/bin/sh
# TransFur managed
app="${XDG_DATA_HOME:-$HOME/.local/share}/transfur-appimage/TransFur.AppImage"
"$app" --send "$@" && notify-send "TransFur" "Open TransFur to confirm sharing"
SCRIPT
        chmod 755 "$script"
        ;;
    *) echo 'Usage: bash packaging/gnome.sh autostart|nautilus' >&2; exit 2 ;;
esac
