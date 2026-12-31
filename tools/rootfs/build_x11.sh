#!/bin/sh
# DreamPlay X11 10-lib rebuild-evidence build (Actions only, heavy lane).
# Fetch-verify (size + SHA-256 + PGP VALIDSIG + COPYING SHA-256, fail
# closed) the 10 candidate tarballs in x11-rebuild-pins.json, build them
# in dependency order into a DESTDIR stage, then run the symbol-superset
# + SONAME gate against the shipped rootfs.tzst. Evidence only: no
# release, no rootfs repack, no manifest pin from this run alone.
# Blockers (docs/X11-REBUILD-DISPATCH.md): apt proto/dev headers are
# UNPINNED (B1), COPYING/signer-key vendoring owed (B2), repack owed (B3).
#
# Usage:
#   sh tools/rootfs/build_x11.sh --pins   # light: print pin lines only
#   DP_X11_ACTIONS=1 sh tools/rootfs/build_x11.sh [workdir]
set -eu
cd "$(dirname "$0")/../.."
PINS_JSON=tools/rootfs/x11-rebuild-pins.json

pins() {
  python3 - "$PINS_JSON" <<'PYEOF'
import json, sys
for c in json.load(open(sys.argv[1]))["components"]:
    print(c["id"], c["name"], c["version_candidate"], c["size"], c["sha256"],
          c["signer_primary_fingerprint"], c["copying"]["sha256"])
PYEOF
}

if [ "${1:-}" = "--pins" ]; then
  pins
  exit 0
fi
if [ "${DP_X11_ACTIONS:-}" != "1" ]; then
  echo "FAIL: heavy build is Actions-only (RAM gate); set DP_X11_ACTIONS=1 there, or use --pins" >&2
  exit 2
fi

WORK="${1:-$PWD/build/x11}"
mkdir -p "$WORK/fetch" "$WORK/gnupg" "$WORK/stage" "$WORK/src"
chmod 700 "$WORK/gnupg"
export GNUPGHOME="$WORK/gnupg"
# TOFU: keys fetched by fingerprint, not yet corroborated via an
# upstream-published fingerprint page (checklist item, B2).
for fpr in 4A193C06D35E7C670FA4EF0BA2FB9E081F2D130E \
           3AB285232C46AE43D8E192F4DAB0F78EA6E7E2D2 \
           19882D92DDA4C400C22C0D56CC2AF4472167BE03; do
  curl -fsSL "https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x$fpr" -o "$WORK/fetch/$fpr.asc"
  gpg --batch --import "$WORK/fetch/$fpr.asc"
  gpg --batch --with-colons --fingerprint "$fpr" | grep -q "^fpr:::::::::$fpr:"
done

pins > "$WORK/pins.txt"
while read -r id name ver size sha signer csha; do
  url="https://xorg.freedesktop.org/releases/individual/lib/$name-$ver.tar.xz"
  curl -fsSL "$url" -o "$WORK/fetch/$name-$ver.tar.xz"
  curl -fsSL "$url.sig" -o "$WORK/fetch/$name-$ver.tar.xz.sig"
  test "$(stat -c%s "$WORK/fetch/$name-$ver.tar.xz")" = "$size"
  echo "$sha  $WORK/fetch/$name-$ver.tar.xz" | sha256sum -c -
  gpg --batch --status-fd 1 --verify "$WORK/fetch/$name-$ver.tar.xz.sig" \
      "$WORK/fetch/$name-$ver.tar.xz" > "$WORK/fetch/$id.gpg.log" 2>&1
  grep -q "VALIDSIG .* $signer" "$WORK/fetch/$id.gpg.log" || { cat "$WORK/fetch/$id.gpg.log"; exit 1; }
  tar -xOf "$WORK/fetch/$name-$ver.tar.xz" "$name-$ver/COPYING" > "$WORK/fetch/$id.COPYING"
  echo "$csha  $WORK/fetch/$id.COPYING" | sha256sum -c -
  echo "OK $id $ver signer=$signer"
done < "$WORK/pins.txt"

export PKG_CONFIG_PATH="$WORK/stage/usr/lib/pkgconfig:$WORK/stage/usr/share/pkgconfig:${PKG_CONFIG_PATH:-}"
while read -r id name ver size sha signer csha; do
  tar -xf "$WORK/fetch/$name-$ver.tar.xz" -C "$WORK/src"
  ( cd "$WORK/src/$name-$ver" && \
    ./configure --prefix=/usr --libdir=/usr/lib --disable-static \
      CFLAGS="-O2 -fPIC" > "$WORK/fetch/$id.configure.log" 2>&1 && \
    make -j"$(nproc)" > "$WORK/fetch/$id.make.log" 2>&1 && \
    make DESTDIR="$WORK/stage" install > "$WORK/fetch/$id.install.log" 2>&1 )
  echo "BUILT $id $ver"
done < "$WORK/pins.txt"
find "$WORK/stage/usr/lib" -maxdepth 1 -name 'libX*.so*' -printf '%f %s\n' | sort | tee "$WORK/built-libs.txt"
test "$(find "$WORK/stage/usr/lib" -maxdepth 1 -name 'libX*.so.*.*' | wc -l)" -ge 10

mkdir -p "$WORK/shipped"
tar --zstd -xf app/app/src/main/assets/rootfs.tzst -C "$WORK/shipped" \
  usr/lib/libXext.so.6.4.0 usr/lib/libXrender.so.1.3.0 usr/lib/libXrandr.so.2.2.0 \
  usr/lib/libXi.so.6.1.0 usr/lib/libXfixes.so.3.1.0 usr/lib/libXcursor.so.1.0.2 \
  usr/lib/libXcomposite.so.1.0.0 usr/lib/libXdmcp.so.6.0.0 usr/lib/libXau.so.6.0.0 \
  usr/lib/libXxf86vm.so.1.0.0
python3 tools/rootfs/symbol_gate.py --self-test
python3 tools/rootfs/symbol_gate.py "$WORK/shipped/usr/lib" "$WORK/stage/usr/lib" | tee "$WORK/symbol-gate.txt"
echo "X11 rebuild evidence complete (artifact only; no repack, no pin, no release)"
