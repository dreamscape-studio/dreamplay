package com.dreamscape.dreamplay.compat2;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pre-launch gate: given what {@link FileDetect} found, the chosen preset,
 * and plain device facts, decide ALLOW / WARN / BLOCK with plain reasons.
 *
 * <p>Honesty rules: a BLOCK is never softened into a fake launch; anti-cheat
 * and DRM are never bypassed or worked around; a preset mismatch suggests the
 * detected preset instead of silently launching the wrong one. The guard
 * produces a decision only — never a command line.
 *
 * <p><b>Device status: NOT RUN.</b> No launch has been guarded on a real
 * device (OPPO A74 gate pending); this is decision logic with planted tests.
 */
public final class LaunchGuard {
    private LaunchGuard() {}

    public enum Verdict { ALLOW, WARN, BLOCK }

    /** Plain facts the Android layer probes; this class stays JVM-testable. */
    public record DeviceFacts(int vulkanMajor, int vulkanMinor, long totalRamMb,
                              boolean supports32Bit, double temperatureCelsius,
                              int batteryPercent, boolean charging) {
        public DeviceFacts {
            if (totalRamMb <= 0) throw new IllegalArgumentException("totalRamMb must be > 0");
            if (batteryPercent < -1 || batteryPercent > 100)
                throw new IllegalArgumentException("batteryPercent must be -1 or 0..100");
        }
        /** Reference weak device: OPPO A74 class, Adreno 610, Vulkan 1.1, 6 GB. */
        public static DeviceFacts oppoA74Reference() {
            return new DeviceFacts(1, 1, 6144, true, 36.0, 80, false);
        }
        boolean vulkanAtLeast11() { return vulkanMajor > 1 || (vulkanMajor == 1 && vulkanMinor >= 1); }
    }

    public record Decision(Verdict verdict, List<String> reasons,
                           EnginePreset suggestedPreset, EnginePreset fallbackPreset) {
        public Decision { reasons = List.copyOf(reasons); }
        public boolean blocked() { return verdict == Verdict.BLOCK; }
    }

    public static Decision check(FileDetect.Detection det, EnginePreset chosen, DeviceFacts dev) {
        Objects.requireNonNull(det, "det");
        Objects.requireNonNull(chosen, "chosen");
        Objects.requireNonNull(dev, "dev");
        List<String> block = new ArrayList<>();
        List<String> warn = new ArrayList<>();

        // --- Hard blocks: no preset change fixes these. ---
        switch (det.kind()) {
            case SCRIPT -> block.add("This is a script, not a game executable. Scripts are never run.");
            case MACHO -> block.add("This is a macOS binary; DreamPlay runs Windows/Linux games.");
            case TRUNCATED -> block.add("The file is incomplete or damaged: " + String.join(" ", det.warnings()));
            case UNKNOWN, ZIP_OTHER -> block.add("Unrecognised file type; import the game's .exe, Linux binary, or .jar instead.");
            default -> { }
        }
        if (det.has(FileDetect.Marker.PATH_TRAVERSAL_ENTRY))
            block.add("Archive contains entries that escape the game folder (../). Refusing to unpack it.");
        if (det.has(FileDetect.Marker.ANTI_CHEAT))
            block.add("Anti-cheat detected. DreamPlay does not bypass anti-cheat; this title cannot run here.");
        if (det.has(FileDetect.Marker.DRM))
            block.add("DRM detected. DreamPlay does not bypass DRM; use a DRM-free copy you own.");
        if (det.has(FileDetect.Marker.KERNEL_DRIVER))
            block.add("The game installs a kernel driver, which cannot run under translation.");
        if (det.graphics().contains(FileDetect.GraphicsHint.DX12))
            block.add("DirectX 12 game: not supported on this device class (needs strong GPU + Vulkan 1.3+). No safe fallback exists.");

        // --- Bitness: the Java32/JNI trap and 32-bit support. ---
        if (chosen.bitness() == EnginePreset.Bitness.ONLY_32 && det.bitness() == 64)
            block.add("64-bit natives cannot load in the 32-bit Java preset. A 32-bit JRE + 32-bit JNI DLLs are required.");
        if (det.bitness() == 32 && !dev.supports32Bit())
            block.add("32-bit game, but this device/runtime has no 32-bit support.");
        if (det.kind() == FileDetect.Kind.JAR && det.has(FileDetect.Marker.NATIVE_64)
                && !det.has(FileDetect.Marker.NATIVE_32))
            block.add("Jar ships only 64-bit native libraries; the Java32 preset cannot load them.");

        // --- Preset vs content mismatch: warn + suggest, never silent. ---
        EnginePreset suggested = det.suggestedPreset();
        if (suggested != null && suggested != chosen && block.isEmpty())
            warn.add("Content looks like " + suggested.id() + " but preset " + chosen.id()
                    + " is selected. Suggested preset: " + suggested.id() + ".");
        if ((det.kind() == FileDetect.Kind.ELF32 || det.kind() == FileDetect.Kind.ELF64)
                && chosen != EnginePreset.LINUX && block.isEmpty())
            warn.add("Linux binary with a Windows preset; the Linux preset (FEX) is the right engine.");
        if ((det.kind() == FileDetect.Kind.PE32 || det.kind() == FileDetect.Kind.PE64)
                && chosen == EnginePreset.LINUX && block.isEmpty())
            warn.add("Windows executable with the Linux preset; pick a Windows preset (DX9/DirectDraw/Java32).");

        // --- Device fit. ---
        EnginePreset fallback = chosen.fallback();
        if (chosen.needsVulkan() && !dev.vulkanAtLeast11()) {
            if (chosen == EnginePreset.DX11)
                block.add("DX11 needs Vulkan 1.1+ (DXVK); this device reports Vulkan "
                        + dev.vulkanMajor() + "." + dev.vulkanMinor() + ".");
            else
                warn.add("Preset " + chosen.id() + " needs Vulkan 1.1+; this device reports Vulkan "
                        + dev.vulkanMajor() + "." + dev.vulkanMinor()
                        + ". Fallback preset: " + (fallback == null ? "none" : fallback.id()) + ".");
        }
        if (chosen.ramLimitMb() > dev.totalRamMb())
            block.add("Preset needs about " + chosen.ramLimitMb() + " MB RAM; device has "
                    + dev.totalRamMb() + " MB.");
        else if (chosen.ramLimitMb() > dev.totalRamMb() * 3 / 4)
            warn.add("Tight RAM: preset budget " + chosen.ramLimitMb() + " MB of "
                    + dev.totalRamMb() + " MB total. Close other apps first.");
        if (!Double.isNaN(dev.temperatureCelsius()) && dev.temperatureCelsius() >= 45.0)
            warn.add("Phone is hot (" + Math.round(dev.temperatureCelsius())
                    + "C). Let it cool down or expect slowdowns.");
        if (dev.batteryPercent() >= 0 && dev.batteryPercent() < 15 && !dev.charging())
            warn.add("Battery below 15% and not charging. Plug in before playing.");
        warn.addAll(det.warnings());

        if (!block.isEmpty())
            return new Decision(Verdict.BLOCK, block, suggested, null);
        if (!warn.isEmpty())
            return new Decision(Verdict.WARN, warn, suggested, fallback);
        return new Decision(Verdict.ALLOW,
                List.of("Preset " + chosen.id() + " matches the detected content ("
                        + det.kind() + ") and fits this device."),
                suggested, fallback);
    }
}
