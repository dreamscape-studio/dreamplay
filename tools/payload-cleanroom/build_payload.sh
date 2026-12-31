#!/bin/sh
# Cross-build the clean-room payload for the rootfs_patches swap.
# Heavy lane: run on GitHub Actions (mingw-w64), not on the RAM-gated
# local VM. Artifact only -- this script never edits rootfs_patches.tzst,
# never releases, and fails closed if a toolchain is missing.
#
# Outputs in $1 (default: build/payload):
#   winhandler.exe  x86_64 Windows (Wine guest agent, UDP 7946/7947)
#   winpreexec      aarch64 Linux ELF (box64 WINPREEXEC hook, POSIX)
#   SHA256SUMS      measured hashes for the SBOM swap commit
set -eu
cd "$(dirname "$0")/../.."
OUT="${1:-build/payload}"
mkdir -p "$OUT"

for tool in x86_64-w64-mingw32-gcc aarch64-linux-gnu-gcc; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "FAIL: $tool missing (install mingw-w64 gcc-aarch64-linux-gnu)" >&2
        exit 3
    }
done

export SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-1767225600}"
# SOURCE_DATE_EPOCH above pins __DATE__/__TIME__; do not add -D__DATE__
# here: unquoted $CFLAGS word-splits inside the quoted date string.
CFLAGS="-std=c11 -Wall -Wextra -Werror -O2"

# shellcheck disable=SC2086
x86_64-w64-mingw32-gcc $CFLAGS \
    -o "$OUT/winhandler.exe" \
    tools/payload-cleanroom/winhandler/winhandler_win32.c \
    tools/payload-cleanroom/winhandler/winhandler_core.c \
    -lws2_32 -lpsapi -Wl,--no-insert-timestamp -s

# shellcheck disable=SC2086
aarch64-linux-gnu-gcc $CFLAGS -static \
    -o "$OUT/winpreexec" \
    tools/payload-cleanroom/winpreexec/winpreexec.c -s

# Fail closed on wrong-format outputs (a host ELF named .exe, etc.).
file "$OUT/winhandler.exe" | grep -q "PE32+.*x86-64" || {
    echo "FAIL: winhandler.exe is not PE32+ x86-64" >&2; exit 4; }
file "$OUT/winpreexec" | grep -q "ELF.*ARM aarch64" || {
    echo "FAIL: winpreexec is not aarch64 ELF" >&2; exit 4; }

(cd "$OUT" && sha256sum winhandler.exe winpreexec > SHA256SUMS && cat SHA256SUMS)
ls -l "$OUT"
echo "PAYLOAD BUILD OK (artifact only; archive swap + SBOM hash update are a separate reviewed commit; device NOT TESTED)"
