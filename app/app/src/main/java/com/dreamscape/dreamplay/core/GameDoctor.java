package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Game Doctor (WinHub idea, original code): diagnose from the session log
 * via {@link Diagnostics}, propose one concrete config fix per finding,
 * and always carry the undo. Fixes are config-only and reversible; the
 * doctor never edits game files, never bypasses protection, and never
 * applies anything without the user accepting the shown plan.
 */
public final class GameDoctor {
    private GameDoctor() {}

    public record Fix(String title, Map<String, String> configChanges,
                      Map<String, String> undo, String explanation) {
        public Fix {
            configChanges = Map.copyOf(configChanges);
            undo = Map.copyOf(undo);
        }
    }

    public record Plan(List<Diagnostics.Diagnosis> diagnoses, List<Fix> fixes) {
        public Plan {
            diagnoses = List.copyOf(diagnoses);
            fixes = List.copyOf(fixes);
        }
    }

    public static Plan examine(String logText, Map<String, String> currentConfig,
                               DeviceProfile device) {
        Objects.requireNonNull(currentConfig, "currentConfig");
        Objects.requireNonNull(device, "device");
        List<Diagnostics.Diagnosis> diagnoses = Diagnostics.analyze(logText);
        List<Fix> fixes = new ArrayList<>();
        for (Diagnostics.Diagnosis d : diagnoses) {
            switch (d.category()) {
                case JNI_JAVA -> fixes.add(fix(currentConfig, "Old Java 32-bit path",
                        Map.of("preset", "OLD_JAVA_32", "graphicsPath", "WINE_D3D",
                                "workingDir", "game-folder", "driveA", "verify-before-launch"),
                        "Java/JNI failure: force the 32-bit WoW64-class path, "
                                + "working directory, and A: verification."));
                case VULKAN -> fixes.add(fix(currentConfig, "Safe graphics path",
                        Map.of("graphicsPath",
                                device.isOldAdreno() ? "DXVK_SAREK" : "WINE_D3D"),
                        "Vulkan failure: step down to the device-safe graphics path."));
                case MEMORY -> fixes.add(fix(currentConfig, "Lower memory pressure",
                        Map.of("width", "960", "height", "540", "fpsCap", "30"),
                        "Out of memory: lower resolution and cap FPS."));
                case THERMAL -> fixes.add(fix(currentConfig, "Thermal step-down",
                        Map.of("fpsCap", "30", "powerControl", "on"),
                        "Thermal throttling: cap FPS and enable local power control."));
                case MISSING_DLL -> fixes.add(fix(currentConfig, "Check redistributables",
                        Map.of("redistCheck", "before-launch"),
                        "Missing DLL " + d.detail()
                                + ": verify bundled redistributables inside this container."));
                case NETWORK_LOGIN, UNKNOWN -> { /* no config fix; diagnosis only */ }
            }
        }
        return new Plan(diagnoses, fixes);
    }

    private static Fix fix(Map<String, String> current, String title,
                           Map<String, String> changes, String explanation) {
        Map<String, String> undo = new LinkedHashMap<>();
        for (String key : changes.keySet()) undo.put(key, current.get(key));
        // Map.copyOf rejects nulls; keep explicit marker for "was absent".
        Map<String, String> undoSafe = new LinkedHashMap<>();
        undo.forEach((k, v) -> undoSafe.put(k, v == null ? "" : v));
        return new Fix(title, changes, undoSafe, explanation);
    }

    /** Apply a fix the user accepted; returns the new config. */
    public static Map<String, String> apply(Map<String, String> current, Fix fix) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(fix, "fix");
        Map<String, String> out = new LinkedHashMap<>(current);
        out.putAll(fix.configChanges());
        return Map.copyOf(out);
    }

    /** Undo a fix; empty-string undo values remove the key. */
    public static Map<String, String> revert(Map<String, String> current, Fix fix) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(fix, "fix");
        Map<String, String> out = new LinkedHashMap<>(current);
        fix.undo().forEach((k, v) -> { if (v.isEmpty()) out.remove(k); else out.put(k, v); });
        return Map.copyOf(out);
    }
}
