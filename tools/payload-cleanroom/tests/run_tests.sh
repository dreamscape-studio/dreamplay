#!/bin/sh
# Build + run all clean-room lane tests. Linux host; the Win32
# backend is not compiled here (no mingw in staging).
set -eu
cd "$(dirname "$0")/.."
BUILD="$(mktemp -d)"
trap 'rm -rf "$BUILD"' EXIT
CFLAGS="-std=c11 -Wall -Wextra -Werror -O2"

gcc $CFLAGS -o "$BUILD/winpreexec" winpreexec/winpreexec.c
gcc $CFLAGS -shared -fPIC -o "$BUILD/udp_shim.so" tests/udp_shim.c -ldl
gcc $CFLAGS -o "$BUILD/test_core" tests/test_core.c winhandler/winhandler_core.c
# Win32 file must at least be inert (empty TU) off Windows.
gcc $CFLAGS -c winhandler/winhandler_win32.c -o "$BUILD/win32_stub.o"

"$BUILD/test_core"
python3 tests/test_winpreexec.py "$BUILD/winpreexec" "$BUILD/udp_shim.so"
echo "ALL TESTS PASSED"
