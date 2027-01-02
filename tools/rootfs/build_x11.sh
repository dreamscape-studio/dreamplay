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
# tools/rootfs/x11-stack.env is the shell-sourceable mirror of the pins
# JSON (10 libs: version/url/size/SHA-256/signer/COPYING hash+bytes/exact
# Q01 SPDX candidate, verified SPDX pinned 2026-12-31). It was missing from the
# e6cbd3d packet (nothing referenced it; signers were hardcoded below),
# so it is now created from the pins and validated field-by-field
# against them on every run: missing/mismatched env fails closed
# before any fetch/build. Override path for tests: DP_X11_STACK_ENV.
#
# Usage:
#   sh tools/rootfs/build_x11.sh --pins       # light: check env, print pins
#   sh tools/rootfs/build_x11.sh --check-env  # light: env vs pins only
#   DP_X11_ACTIONS=1 sh tools/rootfs/build_x11.sh [workdir]
set -eu
cd "$(dirname "$0")/../.."
PINS_JSON=tools/rootfs/x11-rebuild-pins.json
STACK_ENV="${DP_X11_STACK_ENV:-tools/rootfs/x11-stack.env}"

check_env() {
  if [ ! -f "$STACK_ENV" ]; then
    echo "FAIL: x11-stack.env missing: $STACK_ENV (fail closed, no fetch/build)" >&2
    return 3
  fi
  python3 - "$PINS_JSON" "$STACK_ENV" <<'PYEOF'
import json, shlex, sys
pins = json.load(open(sys.argv[1]))
env = {}
for line in open(sys.argv[2]):
    line = line.strip()
    if not line or line.startswith('#'):
        continue
    if '=' not in line:
        print(f"FAIL x11-stack.env: unparsable line {line!r}", file=sys.stderr); sys.exit(3)
    k, v = line.split('=', 1)
    if k in env:
        print(f"FAIL x11-stack.env: duplicate {k}", file=sys.stderr); sys.exit(3)
    env[k] = ' '.join(shlex.split(v)) if v.startswith("'") else v
comps = sorted(pins["components"], key=lambda c: c["build_order"])
want = {
    "X11_STACK_STATUS": pins["status"],
    "X11_STACK_COUNT": str(len(comps)),
    "X11_STACK_IDS": ' '.join(c["id"] for c in comps),
    "X11_STACK_SIGNERS": ' '.join(sorted({c["signer_primary_fingerprint"] for c in comps})),
    "X11_STACK_TARBALL_BYTES": str(sum(c["size"] for c in comps)),
    "X11_STACK_COPYING_BYTES": str(sum(c["copying"]["bytes"] for c in comps)),
}
for c in comps:
    p = c["id"].upper()
    want.update({
        f"{p}_NAME": c["name"],
        f"{p}_VERSION_CANDIDATE": c["version_candidate"],
        f"{p}_URL": c["url"],
        f"{p}_SIGNATURE_URL": c["signature_url"],
        f"{p}_SIZE": str(c["size"]),
        f"{p}_SHA256": c["sha256"],
        f"{p}_SIGNER_PRIMARY_FINGERPRINT": c["signer_primary_fingerprint"],
        f"{p}_COPYING_MEMBER": c["copying"]["member"],
        f"{p}_COPYING_BYTES": str(c["copying"]["bytes"]),
        f"{p}_COPYING_SHA256": c["copying"]["sha256"],
        f"{p}_LICENCE_FILE": c["licence_files"][0],
        f"{p}_LICENCE_SPDX_CANDIDATE_EXACT_Q01": c["licence_spdx_candidate_exact_q01"],
        f"{p}_LICENCE_SPDX_VERIFIED": c["licence_spdx_verified"],
        f"{p}_MANIFEST_STATUS": c["manifest_status"],
    })
bad = [k for k in sorted(set(want) | set(env)) if env.get(k) != want.get(k)]
if bad or len(comps) != 10:
    for k in bad:
        print(f"FAIL x11-stack.env {k}: env={env.get(k)!r} pins={want.get(k)!r}", file=sys.stderr)
    if len(comps) != 10:
        print(f"FAIL pins: {len(comps)} components, want 10", file=sys.stderr)
    sys.exit(3)
spdx = sum(1 for c in comps if c["licence_spdx_verified"] != "UNPINNED")
print(f"x11-stack.env OK: {len(comps)}/10 libs, {len(want)} fields match pins, "
      f"status={pins['status']}, SPDX verified {spdx}/10")
PYEOF
}

pins() {
  python3 - "$PINS_JSON" <<'PYEOF'
import json, sys
for c in json.load(open(sys.argv[1]))["components"]:
    print(c["id"], c["name"], c["version_candidate"], c["size"], c["sha256"],
          c["signer_primary_fingerprint"], c["copying"]["sha256"])
PYEOF
}

check_env
if [ "${1:-}" = "--check-env" ]; then
  exit 0
fi
if [ "${1:-}" = "--pins" ]; then
  pins
  exit 0
fi
if [ "${DP_X11_ACTIONS:-}" != "1" ]; then
  echo "FAIL: heavy build is Actions-only (RAM gate); set DP_X11_ACTIONS=1 there, or use --pins" >&2
  exit 2
fi

WORK="${1:-$PWD/build/x11}"
# Absolutize: the build loop cd's into $WORK/src/<lib> and redirects
# configure/make/install logs to $WORK/fetch/*.log; a relative WORK
# (workflow passes build/x11) would resolve inside the source tree,
# where build/x11/fetch does not exist, and the redirect fails.
case "$WORK" in
  /*) ;;
  *) WORK="$PWD/$WORK" ;;
esac
mkdir -p "$WORK/fetch" "$WORK/gnupg" "$WORK/stage" "$WORK/src"
chmod 700 "$WORK/gnupg"
export GNUPGHOME="$WORK/gnupg"
# Vendored signer keys: resolve each fingerprint to its key_file in
# tools/rootfs/fetch-keys.json and import from the tree; no keyserver
# fetch at build time. Trust basis / TOFU status: see that file's
# description. A signer with no (or conflicting) vendored key fails
# closed before any fetch/build.
# Signer set comes from the validated x11-stack.env (== pins JSON).
. "$STACK_ENV"
vendored_key_file() {
  python3 - "$1" <<'PYEOF'
import json, sys
fpr = sys.argv[1]
keys = json.load(open("tools/rootfs/fetch-keys.json"))["keys"]
matches = sorted({v["key_file"] for v in keys.values()
                  if v["fingerprint"] == fpr})
if len(matches) != 1:
    print(f"FAIL: signer {fpr}: {len(matches)} vendored key_files "
          "in fetch-keys.json (fail closed)", file=sys.stderr)
    sys.exit(3)
print(matches[0])
PYEOF
}
for fpr in $X11_STACK_SIGNERS; do
  key_file=$(vendored_key_file "$fpr")
  case "$key_file" in
    keys/*.asc) ;;
    *) echo "FAIL: signer $fpr: vendored key_file outside keys/: $key_file (fail closed)" >&2; exit 3 ;;
  esac
  case "$key_file" in
    *..*) echo "FAIL: signer $fpr: vendored key_file contains ..: $key_file (fail closed)" >&2; exit 3 ;;
  esac
  if [ ! -f "tools/rootfs/$key_file" ]; then
    echo "FAIL: signer $fpr: vendored key missing: tools/rootfs/$key_file (fail closed)" >&2
    exit 3
  fi
  gpg --batch --import "tools/rootfs/$key_file"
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
# Later libs compile/link against earlier staged libs (libXrandr needs
# Xext.h/extutil.h from libXext and Xrender.h from libXrender, and
# -lXext/-lXrender; libXi/libXcomposite/libXcursor likewise). Their
# .pc files carry prefix=/usr, so pkg-config alone points at the
# system tree, where the workflow deliberately installs no
# libxext-dev/libxrender-dev. Put the stage first for headers/libs.
export CPPFLAGS="-I$WORK/stage/usr/include ${CPPFLAGS:-}"
export LDFLAGS="-L$WORK/stage/usr/lib -Wl,-rpath-link,$WORK/stage/usr/lib ${LDFLAGS:-}"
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
# Archive members carry a ./ prefix (measured: tar -tf rootfs.tzst shows
# ./usr/lib/...); requesting usr/lib/... fails "Not found in archive".
# The archive itself is excluded from the GitHub snapshot, so the
# workflow restores it first via tools/ci/restore-binaries.sh
# (same-upstream pinned, hash-verified); fail closed if absent.
ROOTFS_ARCHIVE="${DP_X11_ROOTFS:-app/app/src/main/assets/rootfs.tzst}"
if [ ! -f "$ROOTFS_ARCHIVE" ]; then
  echo "FAIL: rootfs archive missing: $ROOTFS_ARCHIVE (restore via tools/ci/restore-binaries.sh)" >&2
  exit 1
fi
tar --zstd -xf "$ROOTFS_ARCHIVE" -C "$WORK/shipped" \
  ./usr/lib/libXext.so.6.4.0 ./usr/lib/libXrender.so.1.3.0 ./usr/lib/libXrandr.so.2.2.0 \
  ./usr/lib/libXi.so.6.1.0 ./usr/lib/libXfixes.so.3.1.0 ./usr/lib/libXcursor.so.1.0.2 \
  ./usr/lib/libXcomposite.so.1.0.0 ./usr/lib/libXdmcp.so.6.0.0 ./usr/lib/libXau.so.6.0.0 \
  ./usr/lib/libXxf86vm.so.1.0.0
python3 tools/rootfs/symbol_gate.py --self-test
python3 tools/rootfs/symbol_gate.py "$WORK/shipped/usr/lib" "$WORK/stage/usr/lib" | tee "$WORK/symbol-gate.txt"
echo "X11 rebuild evidence complete (artifact only; no repack, no pin, no release)"
