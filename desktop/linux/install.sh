#!/usr/bin/env bash
# Install, update or remove MusiMax for the current user. No root needed, and nothing is downloaded.
#
#   ./install.sh               install, or update an existing install
#   ./install.sh --uninstall   remove it (your library, playlists and settings are kept)
#
# To try MusiMax without installing it, start ./musimax in this folder.
set -euo pipefail

SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DATA="${XDG_DATA_HOME:-$HOME/.local/share}"
DEST="$HOME/.local/lib/musimax"
LAUNCHER="$HOME/.local/bin/musimax"
DESKTOP="$DATA/applications/musimax.desktop"
ICON="$DATA/icons/hicolor/scalable/apps/musimax.svg"

say()  { printf '%s\n' "$*"; }
fail() { printf 'Error: %s\n' "$*" >&2; exit 1; }

refresh_menus() {
    if command -v update-desktop-database >/dev/null; then
        update-desktop-database "$DATA/applications" >/dev/null 2>&1 || true
    fi
    if command -v gtk-update-icon-cache >/dev/null; then
        gtk-update-icon-cache -f -t "$DATA/icons/hicolor" >/dev/null 2>&1 || true
    fi
    local tool
    for tool in kbuildsycoca6 kbuildsycoca5; do
        if command -v "$tool" >/dev/null; then
            "$tool" >/dev/null 2>&1 || true
            break
        fi
    done
}

[ "$(id -u)" -ne 0 ] || fail "run this as your normal user, not with sudo."

case "${1:-}" in
    "") ;;
    --uninstall)
        rm -rf "$DEST"
        rm -f "$LAUNCHER" "$DESKTOP" "$ICON"
        refresh_menus
        say "MusiMax has been removed. Your library, playlists and settings remain in $DATA/musimax."
        exit 0 ;;
    -h|--help) sed -n '2,/^set /{/^set /d;s/^# \{0,1\}//;p;}' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) fail "unknown option: $1 (try --help)" ;;
esac

[ -x "$SRC/runtime/bin/musimax" ] || fail "run this from the unpacked MusiMax folder."
[ "$(uname -m)" = x86_64 ] || fail "this MusiMax is for 64-bit PCs (x86_64), and this is $(uname -m)."

# Everything else comes with MusiMax; these belong to the desktop.
missing="$(LD_LIBRARY_PATH="$SRC/runtime/lib:$SRC/runtime/lib/server" ldd "$SRC"/native/*.so "$SRC"/runtime/lib/libawt_xawt.so 2>&1 \
    | sed -n 's/^[[:space:]]*\(lib[^ ]*\) => not found.*/\1/p; s/.*version .\(GLIBC_[0-9.]*\). not found.*/\1/p' | sort -u | tr '\n' ' ')"
case "$missing" in
    "") ;;
    *GLIBC*) fail "this Linux is too old: MusiMax needs glibc 2.28 or newer, from 2018." ;;
    *) fail "these system libraries are missing: $missing
On Kubuntu, Ubuntu or Debian:
  sudo apt install libgl1 libfontconfig1 libx11-6 libxext6 libxi6 libxrender1 libxtst6" ;;
esac

# Copy beside the old version, check it, then swap
mkdir -p "$(dirname "$DEST")" "$(dirname "$LAUNCHER")" "$(dirname "$DESKTOP")" "$(dirname "$ICON")"
rm -rf "$DEST.new"
mkdir "$DEST.new"
cp -r "$SRC/lib" "$SRC/native" "$SRC/runtime" "$SRC/licences" "$SRC/musimax" "$SRC/install.sh" "$DEST.new/"
# Prepares Java for this computer, so that MusiMax opens faster. It works without, too.
"$DEST.new/runtime/bin/musimax" -Xshare:dump >/dev/null 2>&1 || true
if ! problem="$("$DEST.new/runtime/bin/musimax" -version 2>&1)"; then
    rm -rf "$DEST.new"
    say "$problem" >&2
    fail "MusiMax couldn't start (see above)."
fi
rm -rf "$DEST"
mv "$DEST.new" "$DEST"

ln -sf "$DEST/musimax" "$LAUNCHER"
cp "$SRC/musimax.svg" "$ICON"
# A full path works even if ~/.local/bin isn't on the desktop's PATH
while IFS= read -r line; do
    case "$line" in Exec=*) line="Exec=\"$DEST/musimax\"" ;; esac
    printf '%s\n' "$line"
done < "$SRC/musimax.desktop" > "$DESKTOP"
refresh_menus

say "MusiMax @VERSION@ is installed. Open it from the application menu."
say "You can delete this folder and the download. To remove MusiMax later: $DEST/install.sh --uninstall"
