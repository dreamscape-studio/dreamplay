#!/bin/bash
# DreamPlay QQQ1 unified variant of ID2 D3D8 probe device gate — DRAFT,
# staging only, not applied. Merges IO1 (hardened verify-evidence:
# START->CREATE8->MODE->DEVICE->FRAMES->PASS each exactly once in order,
# exact restore-line count, settings-<version>.png, present non-empty
# wrong-bitness.log) with IO2 (mechanical verdict modes, see below).
# ID2/IO1/IO2 originals unchanged; this file is the in-lane variant.
# Landing = swap this script in for ID2's (merge owner); no other file
# changes required except documenting EXPECTED_RESTORE_LINES_1_10_3 and
# the --x86_64-not-tested flag in the runbook.
# Integrates GG3 items 1-4 (preconditions, see RUNBOOK.md) with the HM2
# probe runs under DXVK 1.10.3 (d3d8 absent -> builtin) and 2.4.1
# (d3d8 present). Safety pattern from FW2 device-gate.sh.
# Usage:
#   ./device-gate-d3d8.sh static                  # probe hash pins only, no adb
#   SERIAL=emulator-5554 CONFIRM_D3D8_GATE=1 ./device-gate-d3d8.sh device
#   ./device-gate-d3d8.sh verify-evidence <dir>   # mechanical evidence check
#   ./device-gate-d3d8.sh verify-evidence <dir> --x86_64-not-tested=<reason>
# Verdicts (verify-evidence, final line "VERDICT: ...", fail-closed):
#   PASS                                  exit 0  i386+x86_64 all evidence OK
#   PASS (i386) / x86_64 NOT TESTED       exit 3  ONLY with explicit flag+reason
#                                                 and NO x86_64 evidence present;
#                                                 never plain PASS, never exit 0
#   FAIL                                  exit 1  any required evidence bad/missing,
#                                                 incl. partial-without-flag and
#                                                 flag trying to excuse present
#                                                 (passing or failing) x86_64
#   NOT TESTED                            exit 4  evidence dir empty: no run
#                                                 attempted; distinct from FAIL
# Default (no flag) is unchanged from ID2: x86_64 evidence required.
# IO1 hardening applies in every verdict: the flag declares x86_64
# absence only; it never excuses a core evidence gap (marker sequence,
# restore count, settings screenshot, wrong-bitness log).
# EXPECTED_RESTORE_LINES_1_10_3 (default 1): restore lines in
# logcat-1.10.3.txt, one per dxwrapper cache change in the capture
# window; declare the count if the window spanned more. 2.4.1: zero.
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
    # Explicit partial-pass declaration; absent by default (fail-closed).
    X64_NT_REASON=""; X64_NT_FLAG=0
    shift 2 2>/dev/null || true
    for arg in "$@"; do
      case "$arg" in
        --x86_64-not-tested=*) X64_NT_FLAG=1; X64_NT_REASON=${arg#--x86_64-not-tested=} ;;
        *) echo "VERDICT: FAIL"; fail "unknown verify-evidence argument '$arg'; refusing to guess" ;;
      esac
    done
    if [ "$X64_NT_FLAG" = 1 ] && [ -z "$(printf %s "$X64_NT_REASON" | tr -d ' \t')" ]; then
      echo "VERDICT: FAIL"
      fail "--x86_64-not-tested needs a non-empty =<reason> (container-support reason); silent partial pass refused"
    fi
    # Empty dir = no run attempted: NOT TESTED, not FAIL, never PASS.
    if [ -z "$(ls -A "$EV" 2>/dev/null)" ]; then
      echo "VERDICT: NOT TESTED (evidence dir empty; no probe run attempted)"
      exit 4
    fi
    core_ok=1; x64_ok=1; x64_present=0
    for v in 1.10.3 2.4.1; do
      for ext in log exit png; do
        [ -e "$EV/probe-$v-x86_64.$ext" ] && x64_present=1
      done
    done
    # need/forbid/exit_is set the bucket named by $BUCKET (core|x64).
    mark_bad(){ if [ "$BUCKET" = x64 ]; then x64_ok=0; else core_ok=0; fi; }
    need(){ grep -q "$2" "$EV/$1" 2>/dev/null || { echo "MISSING marker '$2' in $1"; mark_bad; }; }
    forbid(){ grep -q "$2" "$EV/$1" 2>/dev/null && { echo "FORBIDDEN marker '$2' in $1"; mark_bad; }; }
    exit_is(){ got=$(cat "$EV/$1" 2>/dev/null | tr -d ' \r\n'); [ "$got" = "$2" ] || { echo "EXIT $1: got '$got' want '$2'"; mark_bad; }; }
    count_occ(){ grep -oF "$2" "$EV/$1" 2>/dev/null | wc -l | tr -d ' '; }
    # IO1: full HM2 marker sequence, each exactly once, strictly in
    # order. (PROBE:INPUT may appear between DEVICE and FRAMES; it is
    # not a sequence marker and does not affect the order check.)
    seq_check(){ # $1=file $2=arch ; BUCKET set by caller
      local f="$EV/$1" a=$2 spec name pat n line prev=0
      [ -f "$f" ] || { echo "MISSING file $1"; mark_bad; return; }
      for spec in "START::^PROBE:START arch=$a( |\$)" \
                  "CREATE8::^PROBE:CREATE8 ok( |\$)" \
                  "MODE::^PROBE:MODE [0-9]+x[0-9]+( |\$)" \
                  "DEVICE::^PROBE:DEVICE ok( |\$)" \
                  "FRAMES::^PROBE:FRAMES presented=" \
                  "PASS::^PROBE:PASS[[:space:]]*\$"; do
        name=${spec%%::*}; pat=${spec#*::}
        n=$(grep -oE "$pat" "$f" 2>/dev/null | wc -l | tr -d ' ')
        if [ "$n" != 1 ]; then
          echo "MARKER $1 PROBE:$name count=$n want exactly 1"; mark_bad; continue
        fi
        line=$(grep -nE "$pat" "$f" | head -n 1 | cut -d: -f1)
        if [ "$line" -le "$prev" ]; then
          echo "ORDER $1 PROBE:$name at line $line, previous marker at line $prev (want START->CREATE8->MODE->DEVICE->FRAMES->PASS)"; mark_bad
        fi
        prev=$line
      done
    }
    check_probe(){ # $1=version $2=arch ; BUCKET set by caller
      seq_check "probe-$1-$2.log" "$2"
      forbid "probe-$1-$2.log" "PROBE:FAIL"
      exit_is "probe-$1-$2.exit" 0
      [ -s "$EV/probe-$1-$2.png" ] || { echo "MISSING screenshot probe-$1-$2.png"; mark_bad; }
    }
    BUCKET=core
    for v in 1.10.3 2.4.1; do
      check_probe "$v" i386
      need "planted-$v-i386.log" "PROBE:FAIL stage=Direct3DCreate8 planted=missing-dll"
      exit_is "planted-$v-i386.exit" 10
      [ -s "$EV/logcat-$v.txt" ] || { echo "MISSING logcat-$v.txt"; core_ok=0; }
      forbid "logcat-$v.txt" "FATAL EXCEPTION"
      # IO1: settings screenshot required per DXVK version (content /
      # note visibility stays human review, as runbook).
      [ -s "$EV/settings-$v.png" ] || { echo "MISSING settings screenshot settings-$v.png"; core_ok=0; }
    done
    # IO1: absent path announces the fallback exactly once per
    # dxwrapper cache change in the capture window (fresh container +
    # logcat -c => 1; declare more, never accept duplicates silently).
    # Present path: exactly zero.
    restore_want=${EXPECTED_RESTORE_LINES_1_10_3:-1}
    case "$restore_want" in
      ''|*[!0-9]*|0)
        echo "EXPECTED_RESTORE_LINES_1_10_3='$restore_want' must be a positive integer (cache-change count)"; core_ok=0; restore_want=1 ;;
    esac
    got=$(count_occ "logcat-1.10.3.txt" "DXVK 1.10.3 has no d3d8.dll; restoring Wine built-in d3d8.dll (Direct3D 8 fallback, not DXVK/D8VK).")
    [ "$got" = "$restore_want" ] || { echo "RESTORE logcat-1.10.3.txt count=$got want exactly $restore_want (one per dxwrapper cache change)"; core_ok=0; }
    got=$(count_occ "logcat-2.4.1.txt" "has no d3d8.dll; restoring")
    [ "$got" = 0 ] || { echo "RESTORE logcat-2.4.1.txt count=$got want exactly 0"; core_ok=0; }
    # Wrong-bitness control must fail visibly, never PASS; IO1: its
    # log is required evidence, not optional when the exit is nonzero.
    [ -s "$EV/wrong-bitness.log" ] || { echo "MISSING/EMPTY wrong-bitness.log (required even when exit is nonzero)"; core_ok=0; }
    forbid "wrong-bitness.log" "PROBE:PASS"
    wb=$(cat "$EV/wrong-bitness.exit" 2>/dev/null | tr -d ' \r\n')
    { [ -n "$wb" ] && [ "$wb" != 0 ]; } || { echo "EXIT wrong-bitness: got '$wb' want nonzero"; core_ok=0; }
    # x86_64 checked whenever any of its evidence exists, flag or not:
    # the flag declares absence, it can never excuse present evidence.
    if [ "$x64_present" = 1 ]; then
      BUCKET=x64
      for v in 1.10.3 2.4.1; do check_probe "$v" x86_64; done
    fi
    verdict_fail(){ echo "VERDICT: FAIL"; fail "$1; screenshots/landed hashes still need human review"; }
    [ "$core_ok" = 1 ] || verdict_fail "evidence check FAILED (i386/planted/logcat/wrong-bitness, see above)"
    if [ "$x64_present" = 1 ]; then
      [ "$x64_ok" = 1 ] || verdict_fail "evidence check FAILED (x86_64 present, see above); --x86_64-not-tested cannot excuse present evidence"
      [ "$X64_NT_FLAG" = 0 ] || verdict_fail "--x86_64-not-tested declared but x86_64 evidence is present and passing; contradictory declaration refused"
      log "verify-evidence PASS (mechanical markers/exits/logcat only)"
      echo "VERDICT: PASS"
      exit 0
    fi
    # No x86_64 evidence at all: partial verdict only on explicit flag.
    if [ "$X64_NT_FLAG" = 1 ]; then
      log "verify-evidence i386 PASS; x86_64 NOT TESTED (reason: $X64_NT_REASON)"
      echo "VERDICT: PASS (i386) / x86_64 NOT TESTED (reason: $X64_NT_REASON)"
      exit 3
    fi
    echo "MISSING x86_64 evidence (probe-{1.10.3,2.4.1}-x86_64.log/.exit/.png) and no --x86_64-not-tested=<reason> flag"
    verdict_fail "partial evidence without explicit x86_64 NOT TESTED declaration; silent partial pass refused" ;;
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
  save probe-*.log/.exit/.png, planted-*.log/.exit, logcat-<v>.txt,
  settings-<v>.png, wrong-bitness.log/.exit
Then: $0 verify-evidence $EV   # add --x86_64-not-tested=<reason> ONLY if
  # the container cannot run x86_64; verdict then PASS (i386)/x86_64 NOT TESTED
EOF
log "device preflight PASS; manual sequence NOT RUN by this script"
