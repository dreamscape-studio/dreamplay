#!/bin/sh
# Dex inventory gate: every DreamPlay class claimed in docs must be present
# as a class in the shipped APK dex (R8 must not silently shrink the product
# again). Usage: check-dex-inventory.sh <apk> [build-tools-dir]
# Expected list measured 2026-12-30 from repo main sources, dedupe archive
# 2026-12-31 (79 descriptors: core 52 incl. LinuxSurfacePolicy+PerfHud,
# compat2 3, diag 5, input 6, stream 4, mods 4,
# com.winlator.core.ComponentManifest, top-level 4). Deliberate archive
# shrink: 5 dedupe duplicates removed, PerfHud relocated to core.
# Subpackages are com.dreamscape.dreamplay.<sub> (siblings of core, not
# core.<sub>). Regenerate/check with lane-ak1-dex/gen_expected.py --check.
# A FAIL means R8/keep regression or a deleted class: fix the keep rule or
# restore the class, never shrink this list to make it pass.
set -eu
APK="$1"
BT="${2:-$HOME/android-sdk/build-tools/35.0.0}"
[ -x "$BT/dexdump" ] || { echo "FAIL dexdump not executable: $BT/dexdump" >&2; exit 2; }
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
cd "$TMP"
unzip -q -o "$APK" 'classes*.dex'
for d in classes*.dex; do
  "$BT/dexdump" -f "$d" 2>/dev/null | grep -oE "L(com/dreamscape/dreamplay/[A-Za-z0-9/$]+|com/winlator/core/ComponentManifest);" || true
done | sort -u > classes.txt
cat > expected.txt <<'EOF'
# core (52, incl. LinuxSurfacePolicy, PerfHud)
Lcom/dreamscape/dreamplay/core/AntiCheatData;
Lcom/dreamscape/dreamplay/core/CachePolicy;
Lcom/dreamscape/dreamplay/core/CommunityConfig;
Lcom/dreamscape/dreamplay/core/CompatProfile;
Lcom/dreamscape/dreamplay/core/ComponentUpdates;
Lcom/dreamscape/dreamplay/core/DeltaUpdate;
Lcom/dreamscape/dreamplay/core/DeveloperMode;
Lcom/dreamscape/dreamplay/core/DeviceProfile;
Lcom/dreamscape/dreamplay/core/DeviceTier;
Lcom/dreamscape/dreamplay/core/Diagnostics;
Lcom/dreamscape/dreamplay/core/DisplayPath;
Lcom/dreamscape/dreamplay/core/EncryptedSync;
Lcom/dreamscape/dreamplay/core/Engine;
Lcom/dreamscape/dreamplay/core/FileDetect;
Lcom/dreamscape/dreamplay/core/FrameMetrics;
Lcom/dreamscape/dreamplay/core/GameDoctor;
Lcom/dreamscape/dreamplay/core/GameNativeLayer;
Lcom/dreamscape/dreamplay/core/GpuVendor;
Lcom/dreamscape/dreamplay/core/GraphicsPath;
Lcom/dreamscape/dreamplay/core/Html5Runtime;
Lcom/dreamscape/dreamplay/core/InputProfile;
Lcom/dreamscape/dreamplay/core/JsonMini;
Lcom/dreamscape/dreamplay/core/LastGoodStore;
Lcom/dreamscape/dreamplay/core/LaunchGuard;
Lcom/dreamscape/dreamplay/core/Library;
Lcom/dreamscape/dreamplay/core/LibraryUx;
Lcom/dreamscape/dreamplay/core/LinuxSurfacePolicy;
Lcom/dreamscape/dreamplay/core/LocalModJournal;
Lcom/dreamscape/dreamplay/core/LogAnalyzer;
Lcom/dreamscape/dreamplay/core/LogSaveManager;
Lcom/dreamscape/dreamplay/core/Mods;
Lcom/dreamscape/dreamplay/core/NativeEnginePolicy;
Lcom/dreamscape/dreamplay/core/PerfHud;
Lcom/dreamscape/dreamplay/core/PerfMetrics;
Lcom/dreamscape/dreamplay/core/PowerControl;
Lcom/dreamscape/dreamplay/core/Preset;
Lcom/dreamscape/dreamplay/core/RuntimeCatalog;
Lcom/dreamscape/dreamplay/core/SaveTransfer;
Lcom/dreamscape/dreamplay/core/SessionAnalyzer;
Lcom/dreamscape/dreamplay/core/SignedProfile;
Lcom/dreamscape/dreamplay/core/SmartSetup;
Lcom/dreamscape/dreamplay/core/SnapshotPolicy;
Lcom/dreamscape/dreamplay/core/StoreAuth;
Lcom/dreamscape/dreamplay/core/StorePolicy;
Lcom/dreamscape/dreamplay/core/StreamingConfig;
Lcom/dreamscape/dreamplay/core/StreamingPair;
Lcom/dreamscape/dreamplay/core/SupplyChain;
Lcom/dreamscape/dreamplay/core/TechniqueRegistry;
Lcom/dreamscape/dreamplay/core/TouchOverlayPolicy;
Lcom/dreamscape/dreamplay/core/UnsupportedGraphicsException;
Lcom/dreamscape/dreamplay/core/UpscalePolicy;
Lcom/dreamscape/dreamplay/core/WasmPluginPolicy;
# compat2 (3)
Lcom/dreamscape/dreamplay/compat2/EnginePreset;
Lcom/dreamscape/dreamplay/compat2/FileDetect;
Lcom/dreamscape/dreamplay/compat2/LaunchGuard;
# diag (5)
Lcom/dreamscape/dreamplay/diag/GameDoctor;
Lcom/dreamscape/dreamplay/diag/LogAnalyzer;
Lcom/dreamscape/dreamplay/diag/Rollback;
Lcom/dreamscape/dreamplay/diag/SignedFiles;
Lcom/dreamscape/dreamplay/diag/SmartSetup;
# input (6)
Lcom/dreamscape/dreamplay/input/AccessibilityLayout;
Lcom/dreamscape/dreamplay/input/GamepadKeyboardEngine;
Lcom/dreamscape/dreamplay/input/HudModel;
Lcom/dreamscape/dreamplay/input/InputRouter;
Lcom/dreamscape/dreamplay/input/ThermalBatteryGuard;
Lcom/dreamscape/dreamplay/input/TouchEngine;
# stream (4)
Lcom/dreamscape/dreamplay/stream/InMemorySyncTransport;
Lcom/dreamscape/dreamplay/stream/PairingManager;
Lcom/dreamscape/dreamplay/stream/StreamSession;
Lcom/dreamscape/dreamplay/stream/SyncEngine;
# mods (4)
Lcom/dreamscape/dreamplay/mods/HostGate;
Lcom/dreamscape/dreamplay/mods/ModLayerStore;
Lcom/dreamscape/dreamplay/mods/PluginSandbox;
Lcom/dreamscape/dreamplay/mods/WasmModuleInspector;
# winlator (1)
Lcom/winlator/core/ComponentManifest;
# top-level (4, retained from previous gate)
Lcom/dreamscape/dreamplay/DeviceProbe;
Lcom/dreamscape/dreamplay/DreamPlayActivity;
Lcom/dreamscape/dreamplay/DreamPlayStore;
Lcom/dreamscape/dreamplay/Integrations;
EOF
fail=0
pass=0
while IFS= read -r cls; do
  case "$cls" in '#'*) continue ;; esac
  if grep -qxF "$cls" classes.txt; then
    echo "PASS $cls in dex"
    pass=$((pass + 1))
  else
    echo "FAIL $cls MISSING from dex"
    fail=1
  fi
done < expected.txt
echo "dex gate: $pass PASS, fail=$fail"
exit $fail
