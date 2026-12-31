#!/bin/bash
# DreamPlay ID2 D3D8 probe device gate — DRAFT, staging only, not applied.
# Integrates GG3 items 1-4 (preconditions, see RUNBOOK.md) with the HM2
# probe runs under DXVK 1.10.3 (d3d8 absent -> builtin) and 2.4.1
# (d3d8 present). Safety pattern from FW2 device-gate.sh.
# Usage:
#   ./device-gate-d3d8.sh static                  # probe hash pins only, no adb
#   SERIAL=emulator-5554 CONFIRM_D3D8_GATE=1 ./device-gate-d3d8.sh device
#   ./device-gate-d3d8.sh verify-evidence <dir>   # mechanical evidence check
# Fail-closed: device mode refuses without SERIAL and CONFIRM_D3D8_GATE=1;
# a non-emulator serial additionally requires CONFIRM_REAL_DEVICE=1.
# Refusals happen before any adb invocation. No mode guesses a device.
set -u
PKG=com.dreamscape.dreamplay
PROBE_DIR=${PROBE_DIR:-$HOME/workspace/dreamplay-staging/lane-hm2-gg3-probe/probe}
ADB=${ADB:-$HOME/android-sdk/platform-tools/adb}
LANE=$(cd "$(dirname "$0")" && pwd)
MODE=${1:-}
# HM2 probe pins (re-measured ID2; rebuild => re-pin, never substitute).
PIN_probe_i386=48a155eace8711fc810d4d20664817b789e0aa61cd043b2c0928bce64aafc619
PIN_probe_x86_64=ca3e3e40d4cc97e53ef53bcffccb8e8eb469337733da3ec6aa095ac6faa0e7c9
PIN_planted_i386=fc9829cf8e8bc9cd37c5c8da65f5ff716bf4eb1209dfd9402f980a504523055d
PIN_planted_x86_64=193a85b3f51f5d0d9178ba7b961c21f5d70c5b71dc358ff2209b668d701522f6
fail(){ echo "GATE FAIL: $*"; exit 1; }
log(){ echo "[$(date -Is)] $*"; }

check_pins(){
  local pair f want got
  for pair in "probe-i386.exe $PIN_probe_i386" "probe-x86_64.exe $PIN_probe_x86_64" \
              "planted-i386.exe $PIN_planted_i386" "planted-x86_64.exe $PIN_planted_x86_64"; do
    set -- $pair; f=$1; want=$2
    [ -f "$PROBE_DIR/$f" ] || fail "missing probe $PROBE_DIR/$f"
    got=$(sha256sum "$PROBE_DIR/$f" | cut -d' ' -f1)
    [ "$got" = "$want" ] || fail "probe hash mismatch $f: $got != $want (rebuild? re-pin in RUNBOOK first)"
    log "pin OK $f"
  done
}

case "$MODE" in
  static)
    check_pins
    log "static PASS (probe pins only; GG3 steps 1-4 and device NOT TESTED)"
    exit 0 ;;
  verify-evidence)
    EV=${2:-}; [ -n "$EV" ] && [ -d "$EV" ] || fail "verify-evidence needs an evidence dir"
    ok=1
    need(){ grep -q "$2" "$EV/$1" 2>/dev/null || { echo "MISSING marker '$2' in $1"; ok=0; }; }
    forbid(){ grep -q "$2" "$EV/$1" 2>/dev/null && { echo "FORBIDDEN marker '$2' in $1"; ok=0; }; }
    exit_is(){ got=$(cat "$EV/$1" 2>/dev/null | tr -d ' \r\n'); [ "$got" = "$2" ] || { echo "EXIT $1: got '$got' want '$2'"; ok=0; }; }
    for v in 1.10.3 2.4.1; do
      for a in i386 x86_64; do
        need "probe-$v-$a.log" "PROBE:START arch=$a"
        need "probe-$v-$a.log" "PROBE:CREATE8 ok"
        need "probe-$v-$a.log" "PROBE:DEVICE ok"
        need "probe-$v-$a.log" "PROBE:FRAMES presented="
        need "probe-$v-$a.log" "PROBE:PASS"
        forbid "probe-$v-$a.log" "PROBE:FAIL"
        exit_is "probe-$v-$a.exit" 0
        [ -s "$EV/probe-$v-$a.png" ] || { echo "MISSING screenshot probe-$v-$a.png"; ok=0; }
      done
      need "planted-$v-i386.log" "PROBE:FAIL stage=Direct3DCreate8 planted=missing-dll"
      exit_is "planted-$v-i386.exit" 10
      [ -s "$EV/logcat-$v.txt" ] || { echo "MISSING logcat-$v.txt"; ok=0; }
      forbid "logcat-$v.txt" "FATAL EXCEPTION"
    done
    # Absent path must announce the fallback; present path must not.
    need "logcat-1.10.3.txt" "DXVK 1.10.3 has no d3d8.dll; restoring Wine built-in d3d8.dll"
    forbid "logcat-2.4.1.txt" "has no d3d8.dll; restoring"
    # Wrong-bitness control must fail visibly, never PASS.
    forbid "wrong-bitness.log" "PROBE:PASS"
    wb=$(cat "$EV/wrong-bitness.exit" 2>/dev/null | tr -d ' \r\n')
    { [ -n "$wb" ] && [ "$wb" != 0 ]; } || { echo "EXIT wrong-bitness: got '$wb' want nonzero"; ok=0; }
    [ "$ok" = 1 ] || fail "evidence check FAILED (see above); screenshots/landed hashes still need human review"
    log "verify-evidence PASS (mechanical markers/exits/logcat only)"
    exit 0 ;;
  device) ;;
  *) fail "unknown/no mode '${MODE}' (static|device|verify-evidence); refusing to guess" ;;
esac

# --- Device guards: all refusals BEFORE adb is invoked ---
[ -n "${SERIAL:-}" ] || fail "SERIAL not set; refusing to guess a device"
[ "${CONFIRM_D3D8_GATE:-}" = 1 ] || fail "CONFIRM_D3D8_GATE=1 not set; device mode needs explicit confirmation"
case "$SERIAL" in
  emulator-*) ;;
  *) [ "${CONFIRM_REAL_DEVICE:-}" = 1 ] || fail "serial $SERIAL is not an emulator; set CONFIRM_REAL_DEVICE=1 only for an approved test device (never Nero's phone without his word)" ;;
esac
check_pins
[ -x "$ADB" ] || fail "adb not found at $ADB"
EV=$LANE/evidence/$(date +%Y%m%d-%H%M%S); mkdir -p "$EV"
A(){ "$ADB" -s "$SERIAL" "$@"; }
"$ADB" devices -l | tee "$EV/adb-devices.txt"
[ "$(A get-state 2>/dev/null)" = device ] || fail "device $SERIAL not in 'device' state"
{
  echo "model=$(A shell getprop ro.product.model)"
  echo "sdk=$(A shell getprop ro.build.version.sdk)"
  echo "abilist64=$(A shell getprop ro.product.cpu.abilist64)"
} | tee "$EV/device.txt"
A shell getprop ro.product.cpu.abilist64 | grep -q arm64-v8a \
  || fail "device has no arm64-v8a; APK is arm64-only"
# Draft boundary: container/DXVK/probe steps are operator-driven per
# RUNBOOK.md step 5 (Winlator UI); this script owns guards, logcat
# capture points, and the mechanical evidence verdict.
cat <<EOF
MANUAL (RUNBOOK step 5, in order 1.10.3 then 2.4.1), evidence -> $EV
  fresh container; settings screenshot; logcat -c before launch;
  landed d3d8 hashes; probe i386+x86_64, planted i386, wrong-bitness;
  save probe-*.log/.exit/.png, planted-*.log/.exit, logcat-<v>.txt
Then: $0 verify-evidence $EV
EOF
log "device preflight PASS; manual sequence NOT RUN by this script"
